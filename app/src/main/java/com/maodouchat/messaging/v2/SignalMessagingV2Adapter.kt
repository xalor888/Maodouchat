package com.maodouchat.messaging.v2

import com.maodouchat.core.crypto.DecryptResult
import com.maodouchat.domain.messaging.MessagingV2Content
import com.maodouchat.domain.messaging.MessagingV2ContentDecision
import com.maodouchat.domain.messaging.MessagingV2ConversationSnapshot
import com.maodouchat.domain.messaging.MessagingV2ConversationSnapshotProvider
import com.maodouchat.domain.messaging.MessagingV2DeviceTarget
import com.maodouchat.domain.messaging.MessagingV2GroupControlPolicy
import com.maodouchat.domain.messaging.MessagingV2StaleGroupControlException
import com.maodouchat.domain.messaging.NoRecipientDevicesException
import com.maodouchat.domain.messaging.OutboxFailurePolicy
import com.maodouchat.crypto.SignalProtocol
import com.maodouchat.data.local.entity.MessagingV2InboxEntity
import com.maodouchat.data.local.entity.MessagingV2OutboxEntity
import com.maodouchat.domain.messaging.DecryptPath
import com.maodouchat.domain.messaging.DuplicateEnvelopeRecovery
import com.maodouchat.domain.messaging.EnvelopeKind
import com.maodouchat.domain.messaging.EnvelopePrepareRoute
import com.maodouchat.domain.messaging.OutboxWireFormat
import com.maodouchat.domain.messaging.PreparedMessageV2
import com.maodouchat.domain.messaging.SENDER_KEY_INSTALL_FAILURE_MESSAGE
import com.maodouchat.domain.messaging.decideDecryptPath
import com.maodouchat.domain.messaging.decideDecryptedEnvelopeContent
import com.maodouchat.domain.messaging.decideDuplicateRecovery
import com.maodouchat.domain.messaging.decideEnvelopePrepareRoute
import com.maodouchat.domain.messaging.decideGroupControlPayload
import com.maodouchat.domain.messaging.decideServiceEnvelopeContent
import com.maodouchat.domain.messaging.decryptFailureMessage
import com.maodouchat.domain.messaging.deviceEnvelopes
import com.maodouchat.domain.messaging.envelopeTargetsCovered
import com.maodouchat.domain.messaging.isSenderKeyInstallFailure
import com.maodouchat.domain.messaging.outboxAttachmentIds
import com.maodouchat.domain.messaging.requiredRecipientIds
import com.maodouchat.domain.messaging.resolveSenderKeyMissingEpoch
import com.maodouchat.domain.messaging.senderKeyEnvelopes
import com.maodouchat.domain.messaging.targetUserIds
import com.maodouchat.network.ApiService
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap

class ApiMessagingV2ConversationSnapshotProvider(
    private val ownerUserId: () -> String,
) : MessagingV2ConversationSnapshotProvider {
    override suspend fun get(token: String, conversationId: String): MessagingV2ConversationSnapshot {
        val owner = ownerUserId().takeIf(String::isNotBlank)
            ?: error("messaging_v2_owner_missing")
        val snapshot = ApiService.getConversationSnapshotV2(token, conversationId).getOrThrow()
        return MessagingV2ConversationSnapshot(
            conversationId = snapshot.conversationId,
            ownerUserId = owner,
            isGroup = snapshot.isGroup,
            memberRevision = snapshot.memberRevision,
            participantUserIds = snapshot.participantUserIds,
            targets = snapshot.targets.mapTo(linkedSetOf()) {
                MessagingV2DeviceTarget(it.userId, it.deviceId)
            },
        )
    }
}

class SignalMessagingV2EnvelopePreparer(
    private val signalProtocol: SignalProtocol,
    private val snapshotProvider: MessagingV2ConversationSnapshotProvider,
    private val ensureGroupReady: suspend (groupId: String, epoch: Long) -> Unit = { _, _ -> },
) : MessagingV2EnvelopePreparer {
    // Json 线程安全，每次发消息都 new 会重复走构建开销，实例级复用（本类由 MessagingV2Runtime 懒加载单例持有）。
    private val json = Json { ignoreUnknownKeys = false }
    private val pendingPreKeyRefreshKeys = ConcurrentHashMap.newKeySet<SnapshotCacheKey>()

    fun invalidateSnapshot(ownerUserId: String, conversationId: String) {
        (snapshotProvider as? CachingMessagingV2ConversationSnapshotProvider)
            ?.invalidate(ownerUserId, conversationId)
    }

    fun requestForceRefresh(ownerUserId: String, conversationId: String) {
        invalidateSnapshot(ownerUserId, conversationId)
        if (ownerUserId.isNotBlank() && conversationId.isNotBlank()) {
            pendingPreKeyRefreshKeys.add(SnapshotCacheKey(ownerUserId, conversationId))
        }
    }

    override suspend fun prepare(token: String, message: MessagingV2OutboxEntity): PreparedMessageV2 {
        val cacheKey = SnapshotCacheKey(message.ownerUserId, message.conversationId)
        val forceRefreshRequested = pendingPreKeyRefreshKeys.contains(cacheKey)
        val lookup = fetchSnapshot(
            token = token,
            ownerUserId = message.ownerUserId,
            conversationId = message.conversationId,
            forceRefresh = forceRefreshRequested,
        )
        return try {
            val prepared = prepareWithSnapshot(
                token = token,
                message = message,
                snapshot = lookup.snapshot,
                forceRefreshSessions = forceRefreshRequested,
            )
            if (forceRefreshRequested) {
                pendingPreKeyRefreshKeys.remove(cacheKey)
            }
            prepared
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            if (lookup.fromCache && shouldRetryWithFreshSnapshot(error)) {
                invalidateSnapshot(message.ownerUserId, message.conversationId)
                val refreshed = fetchSnapshot(
                    token = token,
                    ownerUserId = message.ownerUserId,
                    conversationId = message.conversationId,
                    forceRefresh = true,
                )
                val prepared = prepareWithSnapshot(
                    token = token,
                    message = message,
                    snapshot = refreshed.snapshot,
                    forceRefreshSessions = true,
                )
                if (forceRefreshRequested) {
                    pendingPreKeyRefreshKeys.remove(cacheKey)
                }
                prepared
            } else {
                throw error
            }
        }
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
                if (snapshot.targets.isEmpty()) {
                    return PreparedMessageV2(groupRevision = snapshot.memberRevision, envelopes = emptyList())
                }
                val recipientUserIds = targetUserIds(snapshot.targets)
                val content = decodeContent(message)
                val payload = decideGroupControlPayload(message.kind)
                val encrypted = signalProtocol.encryptMultiRecipientContentEnvelopeForTargets(
                    token = token,
                    recipientIds = recipientUserIds.toList(),
                    plaintext = if (payload.useDecodedBody) content.body else message.localPayload,
                    payloadType = payload.payloadType,
                    includeCurrentUserDevices = true,
                    requiredRecipientIds = requiredRecipientIds(recipientUserIds, snapshot.ownerUserId),
                    expectedDeviceIdsByRecipient = targetDeviceIdsByUser(snapshot.targets),
                    forceRefreshSessions = forceRefreshSessions,
                ).getOrThrow()
                val envelopes = deviceEnvelopes(encrypted.ciphertexts)
                check(envelopeTargetsCovered(envelopes, snapshot.targets)) { "messaging_v2_group_control_coverage_mismatch" }
                PreparedMessageV2(
                    groupRevision = snapshot.memberRevision,
                    envelopes = envelopes,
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
            EnvelopePrepareRoute.DIRECT -> {
                if (snapshot.targets.isEmpty()) {
                    return PreparedMessageV2(
                        groupRevision = null,
                        attachmentIds = outboxAttachmentIds(message.localPayload),
                        envelopes = emptyList(),
                    )
                }
                val recipientUserIds = targetUserIds(snapshot.targets)
                val encrypted = signalProtocol.encryptMultiRecipientContentEnvelopeForTargets(
                    token = token,
                    recipientIds = recipientUserIds.toList(),
                    plaintext = message.localPayload,
                    payloadType = message.kind,
                    includeCurrentUserDevices = true,
                    requiredRecipientIds = requiredRecipientIds(recipientUserIds, snapshot.ownerUserId),
                    expectedDeviceIdsByRecipient = targetDeviceIdsByUser(snapshot.targets),
                    forceRefreshSessions = forceRefreshSessions,
                ).getOrThrow().ciphertexts
                val envelopes = deviceEnvelopes(encrypted)
                check(envelopeTargetsCovered(envelopes, snapshot.targets)) { "messaging_v2_crypto_coverage_mismatch" }
                PreparedMessageV2(groupRevision = null, attachmentIds = outboxAttachmentIds(message.localPayload), envelopes = envelopes)
            }
        }
    }

    private fun targetDeviceIdsByUser(targets: Set<MessagingV2DeviceTarget>): Map<String, Set<Int>> =
        targets.groupBy(keySelector = { it.userId }, valueTransform = { it.deviceId })
            .mapValues { (_, deviceIds) -> deviceIds.toSet() }

    private fun shouldRetryWithFreshSnapshot(error: Exception): Boolean {
        val message = error.message.orEmpty()
        return error is NoRecipientDevicesException ||
            message.contains("messaging_v2_crypto_coverage_mismatch") ||
            message.contains("messaging_v2_group_control_coverage_mismatch") ||
            message.startsWith("sender_key_epoch_changed") ||
            OutboxFailurePolicy.needsFreshEncryption(error)
    }

    // Retained for the E2E test; the rule itself lives in OutboxWireFormat.
    internal fun wireCiphertextType(value: String): String = OutboxWireFormat.ciphertextType(value)

    private fun decodeContent(message: MessagingV2OutboxEntity): MessagingV2Content =
        json.decodeFromString(message.localPayload)
}

fun interface MessagingV2DomainSink {
    /** Must be an idempotent local transaction keyed by envelope.messageId. */
    suspend fun commit(envelope: MessagingV2InboxEntity, content: MessagingV2Content)
}

class SignalMessagingV2EnvelopeProcessor(
    private val signalProtocol: SignalProtocol,
    private val domainSink: MessagingV2DomainSink,
    private val groupRevisionProvider: suspend (String) -> Long?,
    private val onSenderKeyMissing: suspend (MessagingV2InboxEntity, Long) -> Unit = { _, _ -> },
    private val inboxDao: com.maodouchat.data.local.dao.MessagingV2Dao? = null,
    private val onContentRejected: suspend (MessagingV2InboxEntity, String) -> Unit = { _, _ -> },
    private val onContentDegraded: suspend (MessagingV2InboxEntity, String) -> Unit = { _, _ -> },
    private val onFutureGroupEpoch: suspend (MessagingV2InboxEntity, Long?) -> Long? = { _, _ -> null },
) : MessagingV2EnvelopeProcessor {
    override suspend fun process(envelope: MessagingV2InboxEntity) {
        if (envelope.kind == EnvelopeKind.SERVICE) {
            when (val decision = decideServiceEnvelopeContent(
                senderUserId = envelope.senderUserId,
                senderDeviceId = envelope.senderDeviceId,
                ciphertextType = envelope.ciphertextType,
                kind = envelope.kind,
                ciphertext = envelope.ciphertext,
            )) {
                is MessagingV2ContentDecision.Accept -> domainSink.commit(envelope, decision.content)
                is MessagingV2ContentDecision.Degrade -> {
                    onContentDegraded(envelope, decision.reason)
                    domainSink.commit(envelope, decision.content)
                }
                is MessagingV2ContentDecision.Reject -> onContentRejected(envelope, decision.reason)
            }
            return
        }
        val decryptPath = decideDecryptPath(envelope.ciphertextType)
        var currentEpoch: Long? = null
        var decrypted = when (decryptPath) {
            DecryptPath.GROUP -> {
                currentEpoch = groupRevisionProvider(envelope.conversationId)
                signalProtocol.decryptGroupContentEnvelope(
                    senderId = envelope.senderUserId,
                    content = envelope.ciphertext,
                    expectedGroupId = envelope.conversationId,
                    currentEpoch = currentEpoch,
                )
            }
            DecryptPath.DEVICE -> signalProtocol.decryptDeviceCiphertext(
                senderId = envelope.senderUserId,
                senderDeviceId = envelope.senderDeviceId,
                ciphertextType = envelope.ciphertextType,
                ciphertext = envelope.ciphertext,
            )
        }
        if (decrypted == DecryptResult.FutureEpoch && decryptPath == DecryptPath.GROUP) {
            val refreshedRevision = onFutureGroupEpoch(envelope, currentEpoch)
            if (refreshedRevision != null && refreshedRevision > (currentEpoch ?: 0L)) {
                currentEpoch = refreshedRevision
                signalProtocol.clearDecryptRetryStateForSender(envelope.senderUserId)
                decrypted = signalProtocol.decryptGroupContentEnvelope(
                    senderId = envelope.senderUserId,
                    content = envelope.ciphertext,
                    expectedGroupId = envelope.conversationId,
                    currentEpoch = refreshedRevision,
                )
            }
            if (decrypted == DecryptResult.FutureEpoch) {
                val authoritativeRevision = refreshedRevision?.takeIf { it > 0L }
                val envelopeRevision = envelope.groupRevision ?: 0L
                val canRequestSenderKey = authoritativeRevision == null || envelopeRevision <= authoritativeRevision
                if (canRequestSenderKey) {
                    // Never fall back to the known-stale local currentEpoch when requesting a newer key.
                    resolveSenderKeyMissingEpoch(
                        ciphertextType = envelope.ciphertextType,
                        envelopeGroupRevision = envelope.groupRevision,
                        providedRevision = { authoritativeRevision },
                    )?.let { onSenderKeyMissing(envelope, it) }
                }
            }
        }
        when (decrypted) {
            is DecryptResult.Success -> {
                if (envelope.kind == EnvelopeKind.SENDER_KEY) {
                    if (
                        isSenderKeyInstallFailure(
                            signalProtocol.processSenderKeyDistributionEnvelope(
                                senderId = envelope.senderUserId,
                                content = decrypted.plaintext,
                                expectedGroupId = envelope.conversationId,
                                currentEpoch = groupRevisionProvider(envelope.conversationId),
                            ),
                        )
                    ) {
                        error(SENDER_KEY_INSTALL_FAILURE_MESSAGE)
                    }
                } else {
                    // Journal before parsing/commit: the ratchet step is already persisted at
                    // this point, so the journal is the only recovery path when the process
                    // dies before the projection commits.
                    inboxDao?.writePlaintextJournal(
                        envelopeId = envelope.envelopeId,
                        plaintext = decrypted.plaintext,
                        now = System.currentTimeMillis(),
                    )
                    // The sender controls `kind`; binding it after authenticated decryption
                    // prevents DATA disguised as RECEIPT and ACKs poison payloads so they cannot
                    // permanently block the ordered inbox.
                    when (val decision = decideDecryptedEnvelopeContent(envelope.kind, decrypted.plaintext)) {
                        is MessagingV2ContentDecision.Accept -> domainSink.commit(envelope, decision.content)
                        is MessagingV2ContentDecision.Degrade -> {
                            onContentDegraded(envelope, decision.reason)
                            domainSink.commit(envelope, decision.content)
                        }
                        is MessagingV2ContentDecision.Reject -> onContentRejected(envelope, decision.reason)
                    }
                }
            }
            DecryptResult.Duplicate -> {
                // Sender-key installation is idempotent: a replayed distribution after a crash
                // is already installed and must be acknowledged instead of dead-lettered.
                if (envelope.kind == EnvelopeKind.SENDER_KEY) return
                // The ratchet step survived a previous attempt. Recover the projection from the
                // journal written before the original commit; otherwise acknowledge only when
                // the message verifiably reached the timeline. Anything else is retried into
                // the dead-letter path instead of silently losing the body.
                val journaled = inboxDao?.plaintextJournal(envelope.envelopeId)
                when (val recovery = decideDuplicateRecovery(envelope.kind, journaled) {
                    inboxDao?.isMessageProjected(envelope.ownerUserId, envelope.messageId) == true
                }) {
                    DuplicateEnvelopeRecovery.Acknowledge -> Unit
                    DuplicateEnvelopeRecovery.Uncommitted -> error("messaging_v2_duplicate_uncommitted")
                    is DuplicateEnvelopeRecovery.Recover -> {
                        domainSink.commit(envelope, recovery.content)
                        inboxDao?.writePlaintextJournal(envelope.envelopeId, "", System.currentTimeMillis())
                    }
                    // Intentional skips (policy-rejected) and unrecoverable payloads are
                    // acknowledged with the journal cleared so they cannot replay forever.
                    DuplicateEnvelopeRecovery.DiscardJournal ->
                        inboxDao?.writePlaintextJournal(envelope.envelopeId, "", System.currentTimeMillis())
                    is DuplicateEnvelopeRecovery.Unsupported -> {
                        onContentRejected(envelope, recovery.reason)
                        inboxDao?.writePlaintextJournal(envelope.envelopeId, "", System.currentTimeMillis())
                    }
                }
            }
            DecryptResult.NoSession -> {
                resolveSenderKeyMissingEpoch(
                    ciphertextType = envelope.ciphertextType,
                    envelopeGroupRevision = envelope.groupRevision,
                    providedRevision = { currentEpoch ?: groupRevisionProvider(envelope.conversationId) },
                )?.let { onSenderKeyMissing(envelope, it) }
                error(decryptFailureMessage(decrypted))
            }
            DecryptResult.UntrustedIdentity -> error(decryptFailureMessage(decrypted))
            DecryptResult.FutureEpoch -> error(decryptFailureMessage(decrypted))
            DecryptResult.NotForThisDevice -> error(decryptFailureMessage(decrypted))
            DecryptResult.UnsupportedEnvelope -> error(decryptFailureMessage(decrypted))
            DecryptResult.Failed -> error(decryptFailureMessage(decrypted))
        }
    }
}
