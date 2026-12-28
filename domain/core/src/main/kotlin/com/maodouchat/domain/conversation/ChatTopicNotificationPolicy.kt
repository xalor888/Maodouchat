package com.maodouchat.domain.conversation

import com.maodouchat.core.model.Message

/** Resolved topic identifier and optional human-readable title for notification routing and rendering. */
data class ChatTopicNotificationContext(
    val topicId: String,
    val title: String? = null,
)

/** Resolves the human-readable topic for a message without leaking message content. */
object ChatTopicNotificationPolicy {

    private const val MAX_REPLY_CHAIN_DEPTH = 64

    fun resolveForMessage(
        message: Message,
        data: ChatTopicStoreData,
        messagesById: Map<String, Message> = emptyMap(),
    ): ChatTopicNotificationContext? {
        val topicsById = data.topics.associateBy { it.id }
        val visited = HashSet<String>()
        var current: Message? = message
        var steps = 0
        while (current != null && steps < MAX_REPLY_CHAIN_DEPTH) {
            if (!visited.add(current.id)) return null
            val metaTopicId = current.parsedMeta().topicId
                ?.trim()
                ?.takeIf(String::isNotEmpty)
            if (metaTopicId != null) {
                val title = topicsById[metaTopicId]?.title?.trim()?.takeIf(String::isNotBlank)
                return ChatTopicNotificationContext(topicId = metaTopicId, title = title)
            }
            val assignedTopicId = data.messageTopicIds[current.id]
                ?.trim()
                ?.takeIf(String::isNotEmpty)
            if (assignedTopicId != null) {
                val topic = topicsById[assignedTopicId]
                if (topic != null) {
                    val title = topic.title.trim().takeIf(String::isNotBlank)
                    return ChatTopicNotificationContext(topicId = assignedTopicId, title = title)
                }
            }
            val parentId = current.parsedMeta().replyToId?.trim()?.takeIf(String::isNotEmpty) ?: return null
            current = messagesById[parentId]
            steps++
        }
        return null
    }

    fun topicTitleForMessage(
        message: Message,
        data: ChatTopicStoreData,
    ): String? = resolveForMessage(message, data)?.title
}
