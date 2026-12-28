package com.maodouchat.server.repository

import com.maodouchat.server.db.MessagingV2Envelopes
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.model.SenderKeyDistributionStatusResponse
import com.maodouchat.server.model.SenderKeyDistributionTargetResponse
import org.jetbrains.exposed.sql.Op
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.innerJoin
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.selectAll

/**
 * Read-only Sender Key coverage projection.
 *
 * Coverage is derived exclusively from immutable v2 Sender Key messages and
 * their committed per-device envelopes. There is intentionally no client
 * report/write API and no mutable telemetry table that can claim delivery.
 */
class SenderKeyDistributionRepository {

    /** 拉黑对端不参与覆盖判定；在 repository 的 `serverTransaction` 内完成，route 层不碰 Exposed。 */
    suspend fun blockedPeerIds(userId: String, participantIds: List<String>): Set<String> {
        if (userId.isBlank() || participantIds.none { it.isNotBlank() && it != userId }) return emptySet()
        return serverTransaction {
            ConversationVisibility.blockedPeerIdsInTx(userId, participantIds)
        }
    }

    suspend fun getStatus(
        chatId: String,
        senderId: String,
        epoch: Long? = null,
        expectedTargets: Set<Pair<String, Int>>? = null,
        senderDeviceId: Int? = null,
    ): SenderKeyDistributionStatusResponse = serverTransaction {
        val effectiveEpoch = epoch ?: latestDurableEpoch(chatId, senderId, senderDeviceId)
        if (effectiveEpoch == null) {
            return@serverTransaction SenderKeyDistributionStatusResponse(chatId, 0, 0, 0, 0, 0, emptyList())
        }

        val durableTargets = durableSenderKeyTargets(chatId, senderId, effectiveEpoch, senderDeviceId)
        val targetKeys = expectedTargets ?: durableTargets
        val targets = targetKeys
            .map { target ->
                if (target in durableTargets) {
                    SenderKeyDistributionTargetResponse(
                        userId = target.first,
                        deviceId = target.second,
                        status = STATUS_SENT,
                        error = null,
                        updatedAt = System.currentTimeMillis(),
                    )
                } else {
                    SenderKeyDistributionTargetResponse(
                        userId = target.first,
                        deviceId = target.second,
                        status = STATUS_PENDING,
                        error = "device_not_covered",
                        updatedAt = 0L,
                    )
                }
            }
            .sortedWith(compareBy(SenderKeyDistributionTargetResponse::userId, SenderKeyDistributionTargetResponse::deviceId))

        SenderKeyDistributionStatusResponse(
            chatId = chatId,
            epoch = effectiveEpoch,
            total = targets.size,
            sent = targets.count { it.status == STATUS_SENT },
            failed = targets.count { it.status == STATUS_FAILED },
            pending = targets.count { it.status == STATUS_PENDING },
            targets = targets,
        )
    }

    private fun latestDurableEpoch(chatId: String, senderId: String, senderDeviceId: Int?): Long? =
        MessagingV2Messages
            .selectAll()
            .where { senderKeyMessageFilter(chatId, senderId, senderDeviceId) }
            .orderBy(MessagingV2Messages.serverTimestamp to SortOrder.DESC)
            .limit(1)
            .firstOrNull()
            ?.get(MessagingV2Messages.groupRevision)

    private fun durableSenderKeyTargets(
        chatId: String,
        senderId: String,
        epoch: Long,
        senderDeviceId: Int?,
    ): Set<Pair<String, Int>> =
        (MessagingV2Envelopes innerJoin MessagingV2Messages)
            .selectAll()
            .where { senderKeyMessageFilter(chatId, senderId, senderDeviceId, epoch) }
            .mapTo(linkedSetOf()) {
                it[MessagingV2Envelopes.recipientUserId] to it[MessagingV2Envelopes.recipientDeviceId]
            }

    private fun senderKeyMessageFilter(
        chatId: String,
        senderId: String,
        senderDeviceId: Int?,
        epoch: Long? = null,
    ): Op<Boolean> {
        var filter: Op<Boolean> = (MessagingV2Messages.conversationId eq chatId) and
            (MessagingV2Messages.senderUserId eq senderId) and
            (MessagingV2Messages.kind eq KIND_SENDER_KEY)
        if (epoch != null) filter = filter and (MessagingV2Messages.groupRevision eq epoch)
        if (senderDeviceId != null) filter = filter and (MessagingV2Messages.senderDeviceId eq senderDeviceId)
        return filter
    }

    private companion object {
        const val KIND_SENDER_KEY = "SENDER_KEY"
        const val STATUS_SENT = "SENT"
        const val STATUS_FAILED = "FAILED"
        const val STATUS_PENDING = "PENDING"
    }
}
