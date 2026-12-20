package com.maodouchat.crypto

import android.content.Context
import android.util.Log
import com.maodouchat.core.crypto.SenderKeyCoveragePolicy
import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.BotCommandPolicy
import com.maodouchat.domain.messaging.NoRecipientDevicesException
import com.maodouchat.domain.messaging.SenderKeyRetrySessionPolicy
import com.maodouchat.core.model.SenderKeyCoveragePendingException
import com.maodouchat.core.model.SenderKeyDistributionTargetDto
import com.maodouchat.data.local.dao.SenderKeyRetryDao
import com.maodouchat.data.local.entity.SenderKeyRetryEntity
import com.maodouchat.data.local.entity.AttachmentTransferState
import com.maodouchat.data.local.entity.hasCompletedUpload
import com.maodouchat.core.model.MessageType
import com.maodouchat.network.ApiService
import com.maodouchat.network.TokenManager
import com.maodouchat.security.SecureSessionManager
import java.util.UUID

/**
 * Narrow port used by [SenderKeyRetryManager] so the retry orchestration can be
 * tested with a deterministic blocking distributor. Production uses
 * [SenderKeyRetryDistributor].
 */
interface SenderKeyRetryDistributorPort {
    suspend fun ensureSignalReady(token: String, userId: String)
    suspend fun redistribute(task: SenderKeyRetryEntity, token: String, expectedOwnerUserId: String): Long
    suspend fun verifyCoverageComplete(token: String, chatId: String, epoch: Long, expectedOwnerUserId: String): Boolean
    suspend fun clearAttachmentWireForChat(chatId: String)
}

class SenderKeyRetryDistributor(
    private val retryDao: SenderKeyRetryDao,
    private val signalProtocol: SignalProtocol,
    private val tokenManager: TokenManager,
    private val context: Context?,
    private val currentUserId: () -> String?,
    private val setCurrentUserId: (String?) -> Unit,
    private val sessionActive: (String) -> Boolean
) : SenderKeyRetryDistributorPort {
    override suspend fun redistribute(task: SenderKeyRetryEntity, token: String, expectedOwnerUserId: String): Long {
        if (expectedOwnerUserId.isBlank() || task.ownerUserId != expectedOwnerUserId ||
            !SenderKeyRetrySessionPolicy.mayContinueBatch(
                expectedOwnerUserId,
                token,
                tokenManager.getUserId(), SecureSessionManager.isPurgeInProgress(),
            )
        ) {
            error("sender_key_session_changed")
        }
        var liveToken = tokenManager.getToken().orEmpty().ifBlank { token }
        val snapshot = ApiService.getConversationSnapshotV2(liveToken, task.chatId).getOrElse { error ->
            if (error is kotlinx.coroutines.CancellationException) throw error
            // 会话不存在（404 CONVERSATION_NOT_FOUND）或已非会话成员（403 NOT_PARTICIPANT）时清理重试任务，
            // 其它错误交由外层退避重试。ApiException.message 仅含中文错误文案，必须检查 statusCode / serverCode。
            if (shouldClearRetryTask(error)) {
                check(sessionActive(expectedOwnerUserId)) { "sender_key_session_changed" }
                retryDao.delete(expectedOwnerUserId, task.chatId)
                return task.epoch
            }
            throw error
        }
        if (!snapshot.isGroup) {
            check(sessionActive(expectedOwnerUserId)) { "sender_key_session_changed" }
            retryDao.delete(expectedOwnerUserId, task.chatId)
            return snapshot.memberRevision
        }
        val epoch = snapshot.memberRevision
        // Do not send coverage under a different epoch than the retry task expected —
        // that mis-labels server coverage rows and leaves encrypt path on a stale distribution.
        // epoch 0 任务/未知 revision 一律 fail closed，禁止静默用 live epoch 顶替
        if (task.epoch <= 0L || epoch <= 0L || epoch != task.epoch) {
            error("sender_key_epoch_changed:task=${task.epoch},live=$epoch")
        }
        if (!SenderKeyRetrySessionPolicy.mayContinueBatch(
                expectedOwnerUserId,
                tokenManager.getToken().orEmpty().ifBlank { liveToken },
                tokenManager.getUserId(), SecureSessionManager.isPurgeInProgress(),
            )
        ) {
            error("sender_key_session_changed")
        }
        // 优先使用服务端剔除拉黑对端后的可投递成员列表，避免仅剩拉黑成员时永久抛 NoRecipientDevicesException。
        val recipientIds = (snapshot.deliverableParticipantUserIds ?: snapshot.participantUserIds)
            .filter { it.isNotBlank() && !BotCommandPolicy.isBotUserId(it) }
            .distinct()
        // 始终先 mint 本地 distribution：单成员群 / 仅本机多设备也必须有本地 SK，
        // 否则 encrypt 路径 hasGroupDistributionId=false 会永久失败。
        val payload = signalProtocol.createGroupSenderKeyDistribution(task.chatId, epoch)
        val rawEnvelope = signalProtocol.buildSenderKeyDistributionEnvelope(
            task.chatId,
            payload.distributionId,
            payload.message,
            payload.epoch
        )
        // 直接基于服务端 snapshot.targets 判断是否存在可投递设备，不再试加密再丢弃密文（避免空烧双棘轮与 PreKey）。
        val targetDevices = snapshot.targets.filter {
            it.userId.isNotBlank() && !BotCommandPolicy.isBotUserId(it.userId)
        }
        if (targetDevices.isEmpty()) {
            val hasOtherRecipients = recipientIds.any { it.isNotBlank() && it != expectedOwnerUserId }
            if (!hasOtherRecipients) return epoch
            throw NoRecipientDevicesException()
        }

        if (!SenderKeyRetrySessionPolicy.mayContinueBatch(
                expectedOwnerUserId,
                tokenManager.getToken().orEmpty().ifBlank { liveToken },
                tokenManager.getUserId(), SecureSessionManager.isPurgeInProgress(),
            )
        ) {
            error("sender_key_session_changed")
        }
        val messageId = "sk_${UUID.randomUUID()}"
        val app = context as? com.maodouchat.MaodouchatApp
            ?: throw IllegalStateException("sender_key_runtime_unavailable")
        app.messagingV2Outbox.enqueueSenderKeyDistribution(
            conversationId = task.chatId,
            distributionEnvelope = rawEnvelope,
            groupRevision = epoch,
            messageId = messageId,
        )
        check(sessionActive(expectedOwnerUserId)) { "sender_key_session_changed" }
        // The durable outbox item must reach the server before coverage can be considered
        // complete. Returning success here lets a foreground data message race ahead of SKDM.
        throw SenderKeyCoveragePendingException(task.chatId, epoch)
    }

    /** Coverage GET is evaluated against the committed v2 Sender Key mailbox envelopes. */
    override suspend fun verifyCoverageComplete(token: String, chatId: String, epoch: Long, expectedOwnerUserId: String): Boolean {
        if (epoch <= 0L) return false
        val coverageResult = ApiService.getSenderKeyDistributionStatus(
            token = token,
            chatId = chatId,
            epoch = epoch,
            currentDeviceId = signalProtocol.getDeviceId()
        )
        coverageResult.exceptionOrNull()?.let { error ->
            if (error is kotlinx.coroutines.CancellationException) throw error
        }
        if (!sessionActive(expectedOwnerUserId)) return false
        val coverage = coverageResult.getOrNull() ?: return false
        return !SenderKeyCoveragePolicy.requiresDistribution(
            hasLocalDistribution = signalProtocol.groupDistributionUsable(chatId, epoch),
            requestedEpoch = epoch,
            statusEpoch = coverage.epoch,
            targetStatuses = coverage.targets.map(SenderKeyDistributionTargetDto::status)
        )
    }

    override suspend fun clearAttachmentWireForChat(chatId: String) {
        val app = context as? com.maodouchat.MaodouchatApp ?: return
        try {
            val dao = app.database.attachmentTransferDao()
            val ownerUserId = currentUserId() ?: return
            dao.clearWireContentForChat(chatId, ownerUserId = ownerUserId)
            dao.getByChat(chatId, ownerUserId = ownerUserId)
                .filter { it.state == AttachmentTransferState.READY && it.hasCompletedUpload() }
                .forEach {
                    com.maodouchat.attachment.AttachmentTransferScheduler.schedule(
                        app,
                        it.messageId,
                        ownerUserId,
                        replace = true
                    )
                }
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "clearAttachmentWireForChat failed for $chatId", error)
        }
    }

    override suspend fun ensureSignalReady(token: String, userId: String) {
        if (currentUserId() == userId && signalProtocol.isLocalCryptoReadyFor(userId)) return
        if (!signalProtocol.ensureLocalCryptoReady(token, userId)) {
            setCurrentUserId(null)
            error("Signal protocol not ready for sender-key retry")
        }
        setCurrentUserId(userId)
    }

    companion object {
        private const val TAG = "SenderKeyRetryDistributor"

        internal fun shouldClearRetryTask(error: Throwable): Boolean =
            error is ApiException && (
                error.statusCode == 404 ||
                    error.serverCode == "CONVERSATION_NOT_FOUND" ||
                    (error.statusCode == 403 && error.serverCode == "NOT_PARTICIPANT")
                )
    }
}
