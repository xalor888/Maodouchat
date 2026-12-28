package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.R
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus

internal data class TopicReadCursor(
    val messageId: String?,
    val timestampMs: Long,
)

internal fun List<Message>.lastConfirmedTopicMessage(endIndex: Int = lastIndex): Message? {
    if (isEmpty() || endIndex < 0) return null
    val safeEnd = endIndex.coerceAtMost(lastIndex)
    return (safeEnd downTo 0)
        .asSequence()
        .map { index -> this[index] }
        .firstOrNull { message ->
            message.status != MessageStatus.SENDING && message.status != MessageStatus.FAILED
        }
}

internal fun resolveTopicInitialScrollIndex(
    messages: List<Message>,
    firstUnreadMessageId: String?,
    targetMessageId: String? = null,
): Int? {
    if (messages.isEmpty()) return null
    targetMessageId?.trim()?.takeIf(String::isNotEmpty)?.let { targetId ->
        messages.indexOfFirst { message -> message.id == targetId }.takeIf { index -> index >= 0 }?.let { return it }
    }
    return firstUnreadMessageId?.let { targetId ->
        messages.indexOfFirst { message -> message.id == targetId }.takeIf { index -> index >= 0 }
    } ?: messages.lastIndex
}

internal fun shouldAutoScrollTopicList(
    previousCount: Int,
    currentCount: Int,
    isNearBottom: Boolean,
): Boolean = currentCount > previousCount && currentCount > 0 && isNearBottom

internal fun isTopicListNearBottom(
    messageCount: Int,
    lastVisibleIndex: Int,
    canScrollForward: Boolean,
): Boolean {
    if (messageCount <= 0) return true
    return lastVisibleIndex >= messageCount - 1 || !canScrollForward
}

internal fun resolveTopicAutoReadTarget(
    messages: List<Message>,
    lastVisibleIndex: Int,
    isMarkedUnread: Boolean,
): TopicReadCursor? {
    if (messages.isEmpty() || lastVisibleIndex < 0) return null
    val safeEnd = lastVisibleIndex.coerceAtMost(messages.lastIndex)
    val lastConfirmed = messages.lastConfirmedTopicMessage(safeEnd)
    if (lastConfirmed != null) {
        return TopicReadCursor(messageId = lastConfirmed.id, timestampMs = lastConfirmed.timestamp)
    }
    if (isMarkedUnread && safeEnd == messages.lastIndex) {
        return TopicReadCursor(messageId = null, timestampMs = 0L)
    }
    return null
}

internal fun resolveTopicSendHintResId(
    isBlocked: Boolean,
    isMuted: Boolean,
    canSendInTopic: Boolean,
    isTopicClosed: Boolean,
): Int = when {
    isBlocked -> R.string.chat_topic_send_disabled_blocked
    isMuted -> R.string.chat_topic_send_disabled_muted
    !canSendInTopic && isTopicClosed -> R.string.chat_topic_send_disabled_closed
    else -> R.string.chat_topic_send_hint
}
