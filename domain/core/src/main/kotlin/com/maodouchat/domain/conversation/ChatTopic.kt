package com.maodouchat.domain.conversation

data class ChatTopic(
    val id: String,
    val title: String,
    val iconEmoji: String = ChatTopicPolicy.DEFAULT_ICON_EMOJI,
    val isPinned: Boolean = false,
    val isClosed: Boolean = false,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
)

data class ChatTopicStoreData(
    val topics: List<ChatTopic> = emptyList(),
    val messageTopicIds: Map<String, String> = emptyMap(),
) {
    val isEmpty: Boolean
        get() = topics.isEmpty() && messageTopicIds.isEmpty()
}

data class ChatTopicSummary(
    val topic: ChatTopic,
    val messageCount: Int,
    val latestTimestampMs: Long? = null,
    val latestMessagePreview: String? = null,
)

enum class ChatTopicValidationError {
    BLANK_TITLE,
    TITLE_TOO_LONG,
    DUPLICATE_TITLE,
    LIMIT_REACHED,
    NOT_FOUND,
    ASSIGNMENT_LIMIT_REACHED,
    FORBIDDEN,
    MUTED,
    TOPIC_CLOSED,
    RATE_LIMITED,
    MAINTENANCE,
    NETWORK_ERROR,
}

data class ChatTopicMutationResult(
    val data: ChatTopicStoreData,
    val topic: ChatTopic? = null,
    val error: ChatTopicValidationError? = null,
) {
    val isSuccess: Boolean
        get() = error == null
}
