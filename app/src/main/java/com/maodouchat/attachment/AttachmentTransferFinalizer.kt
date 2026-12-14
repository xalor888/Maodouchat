package com.maodouchat.attachment

import android.util.Log
import com.maodouchat.MaodouchatApp
import com.maodouchat.core.model.User
import com.maodouchat.domain.messaging.AttachmentFinalizeFailure
import com.maodouchat.domain.messaging.AttachmentFinalizeOutcome
import com.maodouchat.domain.messaging.composeFinalizeContent
import com.maodouchat.domain.messaging.decideFinalizeFailure
import com.maodouchat.domain.messaging.encodeEncryptedAttachmentReference
import com.maodouchat.domain.messaging.finalizeFailureReason
import com.maodouchat.domain.messaging.isFinalizeChatOwnerConsistent
import com.maodouchat.domain.messaging.isFinalizeEligible
import com.maodouchat.domain.messaging.resolveFinalizeChat
import com.maodouchat.domain.messaging.sendFailureCode
import com.maodouchat.data.local.entity.hasCompletedUpload
import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.MessageType
import com.maodouchat.data.repository.ChatRepository
import com.maodouchat.data.repository.LocalMessageStore
import com.maodouchat.messaging.v2.MessagingV2MessageGateway
import com.maodouchat.core.model.ApiException
import com.maodouchat.network.ApiService
import com.maodouchat.core.model.ChatDto
import com.maodouchat.network.TokenManager
import com.maodouchat.domain.messaging.EncryptedAttachmentReference
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.util.MediaCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Completes the encrypted-reference send independently from any visible chat screen. */
class AttachmentFinalizeUseCase(private val app: MaodouchatApp) {
    suspend fun finalize(messageId: String, expectedOwnerUserId: String): AttachmentFinalizeOutcome {
        val dao = app.database.attachmentTransferDao()
        val tokenManager = TokenManager.getInstance(app)
        if (app.database.messagingV2Dao().isMessageTerminal(expectedOwnerUserId, messageId)) {
            Log.w(TAG, "terminal_before_claim: message=$messageId")
            AttachmentTransferCoordinator.discardTerminal(app, messageId, expectedOwnerUserId)
            return AttachmentFinalizeOutcome.DiscardedTerminal
        }
        if (tokenManager.getUserId().orEmpty() != expectedOwnerUserId) {
            Log.w(TAG, "owner_session_mismatch_before_claim: message=$messageId")
            return AttachmentFinalizeOutcome.AlreadyClaimed
        }
        val sessionToken = tokenManager.getToken().orEmpty()
        if (sessionToken.isBlank() || tokenManager.getUserId().orEmpty() != expectedOwnerUserId) {
            Log.w(TAG, "session_token_unavailable: message=$messageId")
            return AttachmentFinalizeOutcome.AlreadyClaimed
        }
        if (dao.claimForSending(messageId, ownerUserId = expectedOwnerUserId) != 1) {
            Log.w(
                TAG,
                "claim_unavailable: message=$messageId state=${dao.get(messageId, ownerUserId = expectedOwnerUserId)?.state}"
            )
            return AttachmentFinalizeOutcome.AlreadyClaimed
        }
        if (app.database.messagingV2Dao().isMessageTerminal(expectedOwnerUserId, messageId)) {
            Log.w(TAG, "terminal_after_claim: message=$messageId")
            AttachmentTransferCoordinator.discardTerminal(app, messageId, expectedOwnerUserId)
            return AttachmentFinalizeOutcome.DiscardedTerminal
        }
        val transfer = dao.get(messageId, ownerUserId = expectedOwnerUserId)
            ?: run {
                Log.w(TAG, "transfer_missing_after_claim: message=$messageId")
                return AttachmentFinalizeOutcome.AlreadyClaimed
            }
        ensureSessionActive(tokenManager, expectedOwnerUserId)
        val messageType = MessageType.fromWire(transfer.messageType)
        val messageRepo = LocalMessageStore(app.database.messageDao(), app.database)
        val original = messageRepo.getMessageById(messageId)
            ?: return fail(
                dao,
                transfer.messageId,
                expectedOwnerUserId,
                IllegalStateException("attachment_message_missing"),
                tokenManager,
                messageRepo,
                detail = "chat=${transfer.chatId} type=${transfer.messageType}",
            )
        ensureSessionActive(tokenManager, expectedOwnerUserId)
        if (!isFinalizeEligible(
                messageType = messageType,
                hasCompletedUpload = transfer.hasCompletedUpload(),
                senderId = original.senderId,
                ownerUserId = expectedOwnerUserId,
                messageChatId = original.chatId,
                transferChatId = transfer.chatId,
            )
        ) {
            return fail(
                dao,
                transfer.messageId,
                expectedOwnerUserId,
                IllegalStateException("attachment_transfer_invalid"),
                tokenManager,
                messageRepo,
                detail = "type=${transfer.messageType} completed=${transfer.hasCompletedUpload()} " +
                    "senderMatchesOwner=${original.senderId == expectedOwnerUserId} " +
                    "messageChatMatchesTransfer=${original.chatId == transfer.chatId}",
            )
        }
        val attachmentId = transfer.attachmentId
            ?: return fail(
                dao,
                transfer.messageId,
                expectedOwnerUserId,
                IllegalStateException("attachment_id_missing"),
                tokenManager,
                messageRepo,
                detail = "chat=${transfer.chatId}",
            )

        var attachmentReadyVerified = false
        return try {
            // Prefer local chat (offline + cheap peer resolve); network list only if cache miss.
            val chat = resolveChatForFinalize(app, sessionToken, transfer.chatId, expectedOwnerUserId)
                ?: throw IllegalStateException("attachment_chat_missing")
            ensureSessionActive(tokenManager, expectedOwnerUserId)
            if (!isFinalizeChatOwnerConsistent(chat, expectedOwnerUserId)) {
                throw IllegalStateException(
                    "attachment_chat_owner_mismatch: chatType=${chat.chatType} isGroup=${chat.isGroup} " +
                        "participants=${chat.participants.size}"
                )
            }
            ApiService.verifyEncryptedAttachmentReady(
                token = sessionToken,
                chatId = transfer.chatId,
                messageId = messageId,
                attachmentId = attachmentId,
                expectedSha256 = transfer.cipherSha256,
                expectedSize = transfer.cipherSize
            ).getOrThrow()
            ensureSessionActive(tokenManager, expectedOwnerUserId)
            attachmentReadyVerified = true

            val reference = EncryptedAttachmentReference(
                attachmentId = attachmentId,
                keyBase64 = transfer.keyBase64,
                ivBase64 = transfer.ivBase64,
                cipherSha256 = transfer.cipherSha256,
                plainSha256 = transfer.plainSha256,
                cipherSize = transfer.cipherSize,
                fileName = transfer.fileName,
                mimeType = transfer.mimeType,
                plainSize = transfer.plainSize,
                durationMs = transfer.durationMs
            )
            val referencePayload = encodeEncryptedAttachmentReference(reference)
            val finalMeta = original.parsedMeta().copy(
                fileName = transfer.fileName,
                fileMimeType = transfer.mimeType,
                fileSizeBytes = transfer.plainSize,
                voiceDurationMs = transfer.durationMs,
                attachmentId = attachmentId,
                attachmentKeyBase64 = transfer.keyBase64,
                attachmentIvBase64 = transfer.ivBase64,
                attachmentCipherSha256 = transfer.cipherSha256,
                attachmentPlainSha256 = transfer.plainSha256,
                attachmentCipherSize = transfer.cipherSize
            )
            val finalMessage = original.copy(
                chatId = transfer.chatId,
                content = composeFinalizeContent(MediaCache.attachmentUri(attachmentId), finalMeta),
                type = messageType,
                status = MessageStatus.SENDING,
                meta = finalMeta,
            )
            val staged = MessagingV2MessageGateway(
                database = app.database,
                messageStore = messageRepo,
                outbox = app.messagingV2Outbox,
            ).stageAndEnqueue(
                message = finalMessage,
                body = referencePayload,
                type = messageType,
                groupRevision = chat.memberRevision.takeIf { chat.isGroup && it > 0L },
            )
            if (!staged) {
                Log.w(TAG, "stage_rejected_terminal: message=$messageId chat=${transfer.chatId}")
                AttachmentTransferCoordinator.discardTerminal(app, messageId, expectedOwnerUserId)
                return AttachmentFinalizeOutcome.DiscardedTerminal
            }
            Log.i(TAG, "finalize_sent: message=$messageId chat=${transfer.chatId} type=$messageType")
            AttachmentTransferCoordinator.complete(app, messageId, expectedOwnerUserId)
            AttachmentFinalizeOutcome.Sent(finalMessage)
        } catch (cancelled: CancellationException) {
            // Worker stop / coroutine cancel must free the claim; otherwise next finalize sees
            // AlreadyClaimed until STALE_SENDING_MS and attachments appear stuck mid-send.
            // Safe: client message id is idempotent; 409 is accepted above if send already landed.
            if (sessionActive(tokenManager, expectedOwnerUserId)) {
                releaseSendingBestEffort(dao, messageId, expectedOwnerUserId)
            }
            throw cancelled
        } catch (error: Throwable) {
            if (!sessionActive(tokenManager, expectedOwnerUserId)) {
                throw CancellationException("attachment_session_changed").apply { initCause(error) }
            }
            val reason = finalizeFailureReason(error)
            when (decideFinalizeFailure(attachmentReadyVerified, error)) {
                AttachmentFinalizeFailure.ReuploadRequired -> {
                    Log.w(
                        TAG,
                        "verify_reupload_required: message=$messageId code=${sendFailureCode(error)} reason=$reason"
                    )
                    dao.resetForReupload(messageId, "ATTACHMENT_${(error as ApiException).statusCode}", ownerUserId = expectedOwnerUserId)
                    AttachmentFinalizeOutcome.ReuploadRequired
                }
                AttachmentFinalizeFailure.Transient -> {
                    // Keep READY + message SENDING so weak-net does not flash FAILED mid-retry.
                    Log.w(
                        TAG,
                        "finalize_transient: message=$messageId code=${sendFailureCode(error)} reason=$reason"
                    )
                    releaseSendingBestEffort(dao, messageId, expectedOwnerUserId)
                    AttachmentFinalizeOutcome.Transient(error)
                }
                AttachmentFinalizeFailure.Failed -> {
                    Log.w(
                        TAG,
                        "finalize_failed: message=$messageId code=${sendFailureCode(error)} reason=$reason"
                    )
                    ensureSessionActive(tokenManager, expectedOwnerUserId)
                    dao.markFailed(messageId, sendFailureCode(error), ownerUserId = expectedOwnerUserId)
                    ensureSessionActive(tokenManager, expectedOwnerUserId)
                    messageRepo.insertMessage(original.copy(status = MessageStatus.FAILED))
                    AttachmentFinalizeOutcome.Failed(error)
                }
            }
        }
    }

    private suspend fun resolveChatForFinalize(
        app: MaodouchatApp,
        token: String,
        chatId: String,
        ownerUserId: String,
    ): Chat? {
        val chatRepo = ChatRepository(app.database.chatDao(), app.database.userDao())
        val cached = chatRepo.getChatById(chatId)
        if (token.isBlank()) return cached
        val chosen = resolveFinalizeChat(cached, ownerUserId) {
            ApiService.getChats(token).getOrThrow().firstOrNull { it.id == chatId }?.toDomainChat()
        }
            ?: return cached
        // Replace stale local participantIds (old caches could hold only the peer) so later
        // finalizes and chat-detail renders use the authoritative membership.
        if (chosen.refreshCache) chatRepo.cacheChats(listOf(chosen.chat))
        return chosen.chat
    }

    private fun ChatDto.toDomainChat(): Chat = Chat(
        id = id,
        participants = participants.map {
            User(it.id, it.name, it.avatar, it.email, it.isOnline, it.status)
        },
        lastMessage = lastMessage,
        lastMessageType = MessageType.fromWire(lastMessageType),
        lastMessageTime = lastMessageTime,
        unreadCount = unreadCount,
        isGroup = isGroup,
        chatType = chatType,
        groupName = groupName,
        groupAnnouncement = groupAnnouncement,
        groupAvatar = groupAvatar,
        memberRevision = memberRevision,
        pinnedAt = pinnedAt,
        notificationsMuted = notificationsMuted,
        archived = archived,
        markedUnread = markedUnread,
        settingsUpdatedAt = settingsUpdatedAt,
        disappearingMessageSeconds = disappearingMessageSeconds
    )

    private suspend fun fail(
        dao: com.maodouchat.data.local.dao.AttachmentTransferDao,
        messageId: String,
        ownerUserId: String,
        error: Throwable,
        tokenManager: TokenManager,
        messageRepo: LocalMessageStore? = null,
        detail: String = "",
    ): AttachmentFinalizeOutcome.Failed {
        val code = sendFailureCode(error)
        Log.w(TAG, "finalize_${error.message?.substringBefore(':') ?: "failed"}: message=$messageId code=$code $detail")
        ensureSessionActive(tokenManager, ownerUserId)
        dao.markFailed(messageId, code, ownerUserId = ownerUserId)
        // 与 catch 路径一致：把本地消息标为 FAILED，避免进程重启后永远停在 SENDING
        if (messageRepo != null) {
            ensureSessionActive(tokenManager, ownerUserId)
            messageRepo.getMessageById(messageId)?.let { original ->
                ensureSessionActive(tokenManager, ownerUserId)
                messageRepo.insertMessage(original.copy(status = MessageStatus.FAILED))
            }
        }
        return AttachmentFinalizeOutcome.Failed(error)
    }

    private suspend fun releaseSendingBestEffort(
        dao: com.maodouchat.data.local.dao.AttachmentTransferDao,
        messageId: String,
        ownerUserId: String
    ) {
        releaseSendingNonCancellable {
            dao.releaseSending(messageId, ownerUserId = ownerUserId)
        }
    }

    private fun sessionActive(tokenManager: TokenManager, expectedOwnerUserId: String): Boolean =
        com.maodouchat.security.BackgroundSessionGate.mayContinue(
            expectedUserId = expectedOwnerUserId,
        )

    private fun ensureSessionActive(tokenManager: TokenManager, expectedOwnerUserId: String) {
        if (!sessionActive(tokenManager, expectedOwnerUserId)) {
            throw CancellationException("attachment_session_changed")
        }
    }

    private companion object {
        const val TAG = "AttachmentFinalize"
    }
}

/**
 * 取消路径必须用 NonCancellable 包住释放锁：否则 withContext 内的
 * 第一个挂起点会再次抛 CancellationException，claim 永远停在 SENDING。
 */
internal suspend fun releaseSendingNonCancellable(
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    release: suspend () -> Unit,
) {
    withContext(NonCancellable + ioDispatcher) {
        try {
            release()
        } catch (_: Throwable) {
            // A stale SENDING claim is recovered by reconcile after process/work interruption.
        }
    }
}
