package com.maodouchat.messaging.v2

import com.maodouchat.crypto.SignalProtocol
import com.maodouchat.data.local.entity.MessagingV2OutboxEntity
import com.maodouchat.domain.messaging.EnvelopePrepareRoute
import com.maodouchat.domain.messaging.MessagingV2Content
import com.maodouchat.domain.messaging.MessagingV2ConversationSnapshot
import com.maodouchat.domain.messaging.MessagingV2ConversationSnapshotProvider
import com.maodouchat.domain.messaging.MessagingV2DeviceTarget
import com.maodouchat.domain.messaging.MessagingV2GroupControlPolicy
import com.maodouchat.domain.messaging.MessagingV2StaleGroupControlException
import com.maodouchat.domain.messaging.NoRecipientDevicesException
import com.maodouchat.domain.messaging.OutboxFailurePolicy
import com.maodouchat.domain.messaging.OutboxWireFormat
import com.maodouchat.domain.messaging.PreparedMessageV2
import com.maodouchat.domain.messaging.decideEnvelopePrepareRoute
import com.maodouchat.domain.messaging.decideGroupControlPayload
import com.maodouchat.domain.messaging.deviceEnvelopes
import com.maodouchat.domain.messaging.envelopeTargetsCovered
import com.maodouchat.domain.messaging.outboxAttachmentIds
import com.maodouchat.domain.messaging.requiredRecipientIds
import com.maodouchat.domain.messaging.senderKeyEnvelopes
import com.maodouchat.domain.messaging.targetUserIds
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class SignalMessagingV2EnvelopePreparer(
    private val signalProtocol: SignalProtocol,
    private val snapshotProvider: MessagingV2ConversationSnapshotProvider,
    private val ensureGroupReady: suspend (groupId: String, epoch: Long) -> Unit = { _, _ -> },
) : MessagingV2EnvelopePreparer {
    // Json 线程安全，实例级复用（本类由 MessagingV2Runtime 懒加载单例持有）。
    private val json = Json { ignoreUnknownKeys = false }
    private val preKeyRefreshSequence = AtomicLong(0L)
    private val pendingPreKeyRefreshTokens = ConcurrentHashMap<SnapshotCacheKey, Long>()

    fun invalidateSnapshot(ownerUserId: String, conversationId: String) {
        (snapshotProvider as? CachingMessagingV2ConversationSnapshotProvider)
            ?.invalidate(ownerUserId, conversationId)
    }

    fun requestForceRefresh(ownerUserId: String, conversationId: String) {
        invalidateSnapshot(ownerUserId, conversationId)
        if (ownerUserId.isNotBlank() && conversationId.isNotBlank()) {
            pendingPreKeyRefreshTokens[SnapshotCacheKey(ownerUserId, conversationId)] =
                preKeyRefreshSequence.incrementAndGet()
        }
    }

    override suspend fun prepare(token: String, message: MessagingV2OutboxEntity): PreparedMessageV2 {
        val cacheKey = SnapshotCacheKey(message.ownerUserId, message.conversationId)
        val observedRefreshToken = pendingPreKeyRefreshTokens[cacheKey]
        val forceRefreshRequested = observedRefreshToken != null
        val lookup = fetchSnapshot(
            token = token,
            ownerUserId = message.ownerUserId,
            conversationId = message.conversationId,
            forceRefresh = forceRefreshRequested,
        )
        val prepared = try {
            prepareWithSnapshot(
                token = token,
                message = message,
                snapshot = lookup.snapshot,
                forceRefreshSessions = forceRefreshRequested,
            )
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            if (!lookup.fromCache || !shouldRetryWithFreshSnapshot(error)) throw error
            invalidateSnapshot(message.ownerUserId, message.conversationId)
            val refreshed = fetchSnapshot(
                token = token,
                ownerUserId = message.ownerUserId,
                conversationId = message.conversationId,
                forceRefresh = true,
            )
            prepareWithSnapshot(
                token = token,
                message = message,
                snapshot = refreshed.snapshot,
                forceRefreshSessions = true,
            )
        }
        if (observedRefreshToken != null) {
            pendingPreKeyRefreshTokens.remove(cacheKey, observedRefreshToken)
        }
        return prepared
    }

    private suspend fun fetchSnapshot(
        token: String,
        ownerUserId: String,
        conversationId: String,
        forceRefresh: Boolean,
    ): SnapshotLookupResult {
        val caching = snapshotProvider as? CachingMessagingV2ConversationSnapshotProvider
        if (caching != null) {
            return caching.getWithOrigin(
                token = token,
                expectedOwnerUserId = ownerUserId,
                conversationId = conversationId,
                forceRefresh = forceRefresh,
            )
        }
        return SnapshotLookupResult(
            snapshot = snapshotProvider.get(token, conversationId),
            fromCache = false,
        )
    }

    private suspend fun prepareWithSnapshot(
        token: String,
        message: MessagingV2OutboxEntity,
        snapshot: MessagingV2ConversationSnapshot,
        forceRefreshSessions: Boolean,
    ): PreparedMessageV2 {
        require(snapshot.conversationId == message.conversationId) { "messaging_v2_snapshot_mismatch" }
        require(snapshot.ownerUserId == message.ownerUserId) { "messaging_v2_snapshot_owner_mismatch" }
        if (
            snapshot.isGroup &&
            MessagingV2GroupControlPolicy.isStale(
                message.kind,
                message.groupRevision,
                snapshot.memberRevision,
            )
        ) {
            throw MessagingV2StaleGroupControlException()
        }
        return when (
            decideEnvelopePrepareRoute(
                snapshot.isGroup,
                MessagingV2GroupControlPolicy.isGroupControl(message.kind),
            )
        ) {
            EnvelopePrepareRoute.GROUP_CONTROL -> {
                val payload = decideGroupControlPayload(message.kind)
                val plaintext = if (payload.useDecodedBody && snapshot.targets.isNotEmpty()) {
                    decodeContent(message).body
                } else {
                    message.localPayload
                }
                encryptForTargets(
                    token = token,
                    snapshot = snapshot,
                    plaintext = plaintext,
                    payloadType = payload.payloadType,
                    groupRevision = snapshot.memberRevision,
                    attachmentIds = emptyList(),
                    coverageErrorMessage = GROUP_CONTROL_COVERAGE_MISMATCH,
                    forceRefreshSessions = forceRefreshSessions,
                )
            }
            EnvelopePrepareRoute.GROUP_SENDER_KEY -> {
                if (snapshot.targets.isNotEmpty()) {
                    ensureGroupReady(snapshot.conversationId, snapshot.memberRevision)
                }
                val senderKeyEnvelope = signalProtocol.encryptGroupContentEnvelope(
                    groupId = snapshot.conversationId,
                    plaintext = message.localPayload,
                    payloadType = message.kind,
                    epoch = snapshot.memberRevision,
                ).getOrThrow()
                PreparedMessageV2(
                    groupRevision = snapshot.memberRevision,
                    attachmentIds = outboxAttachmentIds(message.localPayload),
                    envelopes = senderKeyEnvelopes(snapshot.targets, senderKeyEnvelope),
                )
            }
            EnvelopePrepareRoute.DIRECT -> encryptForTargets(
                token = token,
                snapshot = snapshot,
                plaintext = message.localPayload,
                payloadType = message.kind,
                groupRevision = null,
                attachmentIds = outboxAttachmentIds(message.localPayload),
                coverageErrorMessage = DIRECT_COVERAGE_MISMATCH,
                forceRefreshSessions = forceRefreshSessions,
            )
        }
    }

    private suspend fun encryptForTargets(
        token: String,
        snapshot: MessagingV2ConversationSnapshot,
        plaintext: String,
        payloadType: String,
        groupRevision: Long?,
        attachmentIds: List<String>,
        coverageErrorMessage: String,
        forceRefreshSessions: Boolean,
    ): PreparedMessageV2 {
        if (snapshot.targets.isEmpty()) {
            return PreparedMessageV2(
                groupRevision = groupRevision,
                attachmentIds = attachmentIds,
                envelopes = emptyList(),
            )
        }
        val recipientUserIds = targetUserIds(snapshot.targets)
        val encrypted = signalProtocol.encryptMultiRecipientContentEnvelopeForTargets(
            token = token,
            recipientIds = recipientUserIds.toList(),
            plaintext = plaintext,
            payloadType = payloadType,
            includeCurrentUserDevices = true,
            requiredRecipientIds = requiredRecipientIds(recipientUserIds, snapshot.ownerUserId),
            expectedDeviceIdsByRecipient = targetDeviceIdsByUser(snapshot.targets),
            forceRefreshSessions = forceRefreshSessions,
        ).getOrThrow()
        val envelopes = deviceEnvelopes(encrypted.ciphertexts)
        check(envelopeTargetsCovered(envelopes, snapshot.targets)) { coverageErrorMessage }
        return PreparedMessageV2(
            groupRevision = groupRevision,
            attachmentIds = attachmentIds,
            envelopes = envelopes,
        )
    }

    private fun targetDeviceIdsByUser(targets: Set<MessagingV2DeviceTarget>): Map<String, Set<Int>> =
        targets.groupBy(keySelector = { it.userId }, valueTransform = { it.deviceId })
            .mapValues { (_, deviceIds) -> deviceIds.toSet() }

    private fun shouldRetryWithFreshSnapshot(error: Exception): Boolean {
        val message = error.message.orEmpty()
        return error is NoRecipientDevicesException ||
            message.contains(DIRECT_COVERAGE_MISMATCH) ||
            message.contains(GROUP_CONTROL_COVERAGE_MISMATCH) ||
            message.startsWith("sender_key_epoch_changed") ||
            OutboxFailurePolicy.needsFreshEncryption(error)
    }

    // Retained for the E2E test; the rule itself lives in OutboxWireFormat.
    internal fun wireCiphertextType(value: String): String = OutboxWireFormat.ciphertextType(value)

    private fun decodeContent(message: MessagingV2OutboxEntity): MessagingV2Content =
        json.decodeFromString(message.localPayload)

    private companion object {
        const val DIRECT_COVERAGE_MISMATCH = "messaging_v2_crypto_coverage_mismatch"
        const val GROUP_CONTROL_COVERAGE_MISMATCH = "messaging_v2_group_control_coverage_mismatch"
    }
}
