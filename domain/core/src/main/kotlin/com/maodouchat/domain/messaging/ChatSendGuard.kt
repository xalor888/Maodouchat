package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.MarkdownDetectionPolicy
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.ChatDetailUiState

/**
 * 发送/重试的准入判定（G66，从 `ChatDetailViewModel.sendMessage()` 90 行与
 * `retrySendMessage()` 68 行里抽出共用的守卫逻辑）。
 *
 * 为什么抽它：这些守卫此前一个用例都没有，而每一条都对应一种真实的用户可见故障：
 * 空文本发出空气泡、未登录/被屏蔽时请求白跑一圈才报错、普通成员能 @所有人、
 * 重试能把别人的失败消息重发一遍。它们还散在两处，改一处忘另一处就会分叉。
 *
 * 设计约束：纯对象，不碰 Coroutine / Room / ApiService / Android 资源。
 * 需要资源的文案由调用方按 `reason` 自己映射，测试因此完全确定。
 */
object ChatSendGuard {

    /** 输入框硬上限（与服务端限制对齐，超长在前端就截断，不让请求白跑）。 */
    const val MAX_TEXT_LENGTH: Int = 4_000

    /** 能走「文本重试」路径的消息类型。附件型另走附件重试。 */
    private val TEXT_RETRY_TYPES = setOf(
        MessageType.TEXT,
        MessageType.MARKDOWN,
        MessageType.STICKER,
        MessageType.LOCATION,
        MessageType.NUDGE,
    )

    // 角色未加载（null）时 fail-open，避免刚进群的管理员在成员刷新前被误拦。
    // 发送守卫与输入框 @所有人开关共用同一判定。
    fun canMentionEveryone(myRole: String?, isGroup: Boolean): Boolean {
        if (!isGroup) return true
        val role = myRole?.uppercase()
        return role == null || role == "OWNER" || role == "ADMIN"
    }

    /**
     * 发送准入。
     *
     * @param mentionsEnabled 功能开关：关着时完全不提取 mention，也不做 @所有人 权限判定
     * @param replyTarget 被回复的消息（仅取其 id）
     * @param forcedMeta 非空时原样采用（定时消息等路径自带 meta）
     */
    fun checkSend(
        state: ChatDetailUiState,
        ownerUserId: String,
        token: String,
        silent: Boolean?,
        forceText: String?,
        mentionsEnabled: Boolean,
        replyTarget: Message? = null,
        forcedMeta: MessageMeta? = null,
        topicId: String? = null,
    ): SendDecision {
        // 允许快速连续发消息（多条在途）：不再因 state.isSending 硬拒绝。
        // 输入框发送后同步清空，重复双击自然命中下方 BLANK 守卫。

        val rawText = (forceText ?: state.inputText).trim()
        val text = if (rawText.length > MAX_TEXT_LENGTH) rawText.take(MAX_TEXT_LENGTH) else rawText
        if (text.isBlank()) return SendDecision.Reject(SendRejectReason.BLANK)

        if (token.isBlank() || ownerUserId.isBlank()) {
            return SendDecision.Reject(SendRejectReason.NO_SESSION)
        }
        if (state.isContactBlocked) return SendDecision.Reject(SendRejectReason.BLOCKED)

        val isGroup = state.chat?.isGroup == true
        val wantSilent = silent ?: state.silentSend
        val participants = state.chat?.participants.orEmpty()

        val extractedMentions = if (isGroup && mentionsEnabled) {
            MentionPolicy.extractMentionIds(text, participants, ownerUserId)
        } else {
            emptyList()
        }
        val mentionEveryoneAllowed = canMentionEveryone(state.myMemberRole, isGroup)
        if (isGroup && extractedMentions.contains(MentionPolicy.EVERYONE_ID) && !mentionEveryoneAllowed) {
            return SendDecision.Reject(SendRejectReason.MENTION_EVERYONE_FORBIDDEN)
        }

        val looksMd = MarkdownDetectionPolicy.looksLikeMarkdown(text)
        val cleanTopicId = topicId?.trim()?.takeIf { it.isNotEmpty() }
        val baseMeta = forcedMeta ?: MessageMeta(
            mentions = extractedMentions,
            replyToId = replyTarget?.id,
            markdown = looksMd,
            silent = wantSilent,
            topicId = cleanTopicId,
        )
        val meta = if (cleanTopicId != null && baseMeta.topicId == null) {
            baseMeta.copy(topicId = cleanTopicId)
        } else {
            baseMeta
        }
        val messageType = if (looksMd) MessageType.MARKDOWN else MessageType.TEXT

        return SendDecision.Allow(
            text = text,
            meta = meta,
            messageType = messageType,
            // forceText（定时消息立即发送）不读取输入框、不扰动用户草稿
            clearDraft = forceText == null,
            // 只有真的用上了粘性 silentSend 才需要一次性消费它
            consumeSilent = silent == null && state.silentSend,
        )
    }

    /** 重试准入：只放行「我自己的、失败的、类型可文本重发」的消息。 */
    fun checkRetry(
        state: ChatDetailUiState,
        messageId: String,
        ownerUserId: String,
        token: String,
    ): ChatRetryDecision {
        val failed = state.messages.find { it.id == messageId }
            ?: return ChatRetryDecision.Reject(RetryRejectReason.NOT_FOUND)
        if (failed.senderId != ownerUserId) {
            return ChatRetryDecision.Reject(RetryRejectReason.NOT_MY_MESSAGE)
        }
        if (failed.status != MessageStatus.FAILED) {
            return ChatRetryDecision.Reject(RetryRejectReason.NOT_FAILED)
        }
        if (token.isBlank() || ownerUserId.isBlank()) {
            return ChatRetryDecision.Reject(RetryRejectReason.NO_SESSION)
        }
        if (failed.type in RELIABLE_ATTACHMENT_TYPES) {
            return ChatRetryDecision.NeedsAttachmentRetry(failed)
        }
        if (failed.type !in TEXT_RETRY_TYPES) {
            return ChatRetryDecision.Reject(RetryRejectReason.UNSUPPORTED_TYPE)
        }
        return ChatRetryDecision.Allow(failed)
    }

}
