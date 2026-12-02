package com.maodouchat.domain.messaging

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.MessageType

enum class AttachmentFinalizeFailure {
    ReuploadRequired,
    Transient,
    Failed,
}

/** 收尾准入：可靠类型、上传已完成、发送方即属主、消息会话与传输行会话一致。 */
fun isFinalizeEligible(
    messageType: MessageType,
    hasCompletedUpload: Boolean,
    senderId: String,
    ownerUserId: String,
    messageChatId: String,
    transferChatId: String,
): Boolean = messageType in RELIABLE_ATTACHMENT_TYPES &&
    hasCompletedUpload &&
    senderId == ownerUserId &&
    messageChatId == transferChatId

/**
 * 收尾前的本地会话属主校验。
 *
 * 服务端会话列表包含全部成员，但历史缓存的单聊行可能只留了对方（#2404 之前的
 * `participants.first()` 口径）。单聊/密聊允许这种仅含 peer 的缓存形态；真正的
 * 成员归属仍由 `verifyEncryptedAttachmentReady` 与消息发送的服务端鉴权兜底。
 * 群聊/频道必须见到本人，否则拒绝收尾，避免把附件错投到不属于当前账号的群。
 */
fun isFinalizeChatOwnerConsistent(chat: Chat, ownerUserId: String): Boolean {
    if (ownerUserId.isBlank()) return false
    if (chat.participants.any { it.id == ownerUserId }) return true
    val directLike = !chat.isGroup && (chat.chatType == "DIRECT" || chat.chatType == "SECRET")
    return directLike && chat.participants.size == 1 && chat.participants.single().id.isNotBlank()
}

/** Finalize 使用的会话快照：优先本地，本地缺属主时用服务端结果并回写缓存。 */
data class FinalizeChatCandidate(val chat: Chat, val refreshCache: Boolean)

fun chooseFinalizeChat(
    cached: Chat?,
    remote: Chat?,
    ownerUserId: String,
): FinalizeChatCandidate? {
    if (cached != null && isFinalizeChatOwnerConsistent(cached, ownerUserId)) {
        return FinalizeChatCandidate(cached, refreshCache = false)
    }
    if (remote != null && isFinalizeChatOwnerConsistent(remote, ownerUserId)) {
        return FinalizeChatCandidate(remote, refreshCache = true)
    }
    return cached?.let { FinalizeChatCandidate(it, refreshCache = false) }
}

/**
 * Finalize 会话解析：一致缓存直接命中，保持离线可用；只有缺失或属主不一致
 * 才调用 [loadRemote] 拉取权威快照。
 */
suspend fun resolveFinalizeChat(
    cached: Chat?,
    ownerUserId: String,
    loadRemote: suspend () -> Chat?,
): FinalizeChatCandidate? {
    if (cached != null && isFinalizeChatOwnerConsistent(cached, ownerUserId)) {
        return FinalizeChatCandidate(cached, refreshCache = false)
    }
    return chooseFinalizeChat(cached, loadRemote(), ownerUserId)
}

/** 收尾失败处置：未验就绪的 400/404/410 走重传；可重试走暂态；其余失败。 */
fun decideFinalizeFailure(attachmentReadyVerified: Boolean, error: Throwable): AttachmentFinalizeFailure {
    val staleUpload = !attachmentReadyVerified && error is ApiException && error.statusCode in setOf(400, 404, 410)
    return when {
        staleUpload -> AttachmentFinalizeFailure.ReuploadRequired
        AttachmentSendAfterUploadPolicy.isRetryable(error) -> AttachmentFinalizeFailure.Transient
        else -> AttachmentFinalizeFailure.Failed
    }
}

/** 收尾失败码：SEND_ + 异常类简单名，最多 60 字。 */
fun sendFailureCode(error: Throwable): String = "SEND_${error.javaClass.simpleName.take(60)}"

/**
 * 诊断用失败分支：只暴露内部 attachment_* code 或 HTTP 状态，绝不带
 * [ApiException.serverMessage] / 文件信息 / 密钥，避免日志泄漏内容。
 */
fun finalizeFailureReason(error: Throwable): String = when (error) {
    is ApiException -> error.statusCode?.let { "api_http_$it" } ?: "api_${error.kind.name.lowercase()}"
    is IllegalStateException -> error.message
        ?.substringBefore(':')
        ?.trim()
        ?.takeIf { it.startsWith("attachment_") }
        ?: "illegal_state"
    else -> error.javaClass.simpleName
}
