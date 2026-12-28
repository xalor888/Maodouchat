package com.maodouchat.domain.conversation

import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus

internal object ChatTopicMessageResolution {
    private const val MAX_REPLY_CHAIN_DEPTH = 64

    fun resolveTopicForMessage(
        data: ChatTopicStoreData,
        messageId: String,
        messagesById: Map<String, Message>,
    ): ChatTopic? {
        if (messageId.isBlank() || data.topics.isEmpty() || data.messageTopicIds.isEmpty()) {
            return null
        }
        val topicsById = data.topics.associateBy { it.id }
        val visited = HashSet<String>()
        var currentId: String? = messageId
        var steps = 0
        while (currentId != null && steps < MAX_REPLY_CHAIN_DEPTH) {
            if (!visited.add(currentId)) return null
            val assignedTopicId = data.messageTopicIds[currentId]
            if (assignedTopicId != null) {
                val topic = topicsById[assignedTopicId]
                if (topic != null) return topic
            }
            currentId = messagesById[currentId]?.parsedMeta()?.replyToId?.takeIf { it.isNotBlank() }
            steps++
        }
        return null
    }

    fun resolveTopicsByMessageId(
        data: ChatTopicStoreData,
        messages: List<Message>,
    ): Map<String, ChatTopic> {
        if (data.topics.isEmpty() || data.messageTopicIds.isEmpty()) return emptyMap()
        val messagesById = messages.associateBy { it.id }
        val result = HashMap<String, ChatTopic>()
        for (message in messages) {
            val resolved = resolveTopicForMessage(data, message.id, messagesById)
            if (resolved != null) {
                result[message.id] = resolved
            }
        }
        return result
    }

    fun messagesInTopic(
        data: ChatTopicStoreData,
        topicId: String,
        messages: List<Message>,
    ): List<Message> {
        if (topicId.isBlank() || data.topics.none { it.id == topicId }) return emptyList()
        val messagesById = messages.associateBy { it.id }
        return messages
            .filter { message -> resolveTopicForMessage(data, message.id, messagesById)?.id == topicId }
            .sortedWith(compareBy<Message> { it.timestamp }.thenBy { it.id })
    }

    fun visibleMessagesInTopic(
        data: ChatTopicStoreData,
        topicId: String,
        messages: List<Message>,
        currentUserId: String,
    ): List<Message> {
        val cleanTopicId = topicId.trim()
        if (cleanTopicId.isEmpty() || data.topics.none { it.id == cleanTopicId }) return emptyList()
        val resolved = messagesInTopic(data, cleanTopicId, messages)
        if (currentUserId.isBlank()) return resolved
        val existingIds = resolved.mapTo(HashSet()) { it.id }
        val pendingOwn = messages.filter { message ->
            message.id !in existingIds &&
                message.senderId == currentUserId &&
                (message.status == MessageStatus.SENDING || message.status == MessageStatus.FAILED) &&
                message.parsedMeta().topicId == cleanTopicId
        }
        if (pendingOwn.isEmpty()) return resolved
        return (resolved + pendingOwn).sortedWith(compareBy<Message> { it.timestamp }.thenBy { it.id })
    }
}
