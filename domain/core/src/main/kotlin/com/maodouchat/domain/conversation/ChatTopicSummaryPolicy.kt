package com.maodouchat.domain.conversation

import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType

internal object ChatTopicSummaryPolicy {
    fun unreadInfoForTopic(
        data: ChatTopicStoreData,
        topicId: String,
        messages: List<Message>,
        currentUserId: String,
        isSyncedGroup: Boolean,
    ): ChatTopicUnreadInfo {
        val cleanData = ChatTopicNormalization.normalizeData(data)
        val cleanTopicId = topicId.trim()
        if (cleanTopicId.isEmpty() || cleanData.topics.none { it.id == cleanTopicId }) {
            return ChatTopicUnreadInfo()
        }
        val messagesById = messages.associateBy { it.id }
        val topicMessages = ChatTopicMessageResolution.messagesInTopic(cleanData, cleanTopicId, messages)
        return computeUnreadInfoForMessages(
            data = cleanData,
            topicId = cleanTopicId,
            topicMessages = topicMessages,
            messagesById = messagesById,
            currentUserId = currentUserId,
            isSyncedGroup = isSyncedGroup,
        )
    }

    fun totalUnreadMessages(summaries: List<ChatTopicSummary>): Int =
        summaries.sumOf { it.unreadCount }

    fun totalUnreadTopics(summaries: List<ChatTopicSummary>): Int =
        summaries.count { it.hasUnread }

    fun summarizeTopics(
        data: ChatTopicStoreData,
        messages: List<Message>,
        previewOf: (Message) -> String,
        currentUserId: String,
        isSyncedGroup: Boolean,
    ): List<ChatTopicSummary> {
        val cleanData = ChatTopicNormalization.normalizeData(data)
        if (cleanData.topics.isEmpty()) return emptyList()
        val grouped = HashMap<String, MutableList<Message>>()
        val resolved = ChatTopicMessageResolution.resolveTopicsByMessageId(cleanData, messages)
        val messagesById = messages.associateBy { it.id }
        for (message in messages) {
            val topic = resolved[message.id] ?: continue
            grouped.getOrPut(topic.id) { ArrayList() }.add(message)
        }
        return cleanData.topics.map { topic ->
            val topicMessages = grouped[topic.id].orEmpty()
                .sortedWith(compareBy<Message> { it.timestamp }.thenBy { it.id })
            val latest = topicMessages.lastOrNull()
            val unread = computeUnreadInfoForMessages(
                data = cleanData,
                topicId = topic.id,
                topicMessages = topicMessages,
                messagesById = messagesById,
                currentUserId = currentUserId,
                isSyncedGroup = isSyncedGroup,
            )
            ChatTopicSummary(
                topic = topic,
                messageCount = topicMessages.size,
                latestTimestampMs = latest?.timestamp,
                latestMessagePreview = latest?.let(previewOf)?.takeIf { it.isNotBlank() },
                unreadCount = unread.unreadCount,
                isMarkedUnread = unread.isMarkedUnread,
                firstUnreadMessageId = unread.firstUnreadMessageId,
            )
        }
    }

    private fun computeUnreadInfoForMessages(
        data: ChatTopicStoreData,
        topicId: String,
        topicMessages: List<Message>,
        messagesById: Map<String, Message>,
        currentUserId: String,
        isSyncedGroup: Boolean,
    ): ChatTopicUnreadInfo {
        val readState = data.readStates[topicId]
        val isMarkedUnread = readState?.markedUnread == true
        val lastReadTs = readState?.lastReadTimestampMs ?: 0L
        val lastReadMsgId = readState?.lastReadMessageId
        val lastReadLocalTs = lastReadMsgId?.let { messagesById[it]?.timestamp }
        val localUnread = topicMessages.filter { message ->
            if (message.type == MessageType.SK_DIST) return@filter false
            if (message.status == MessageStatus.SENDING || message.status == MessageStatus.FAILED) return@filter false
            if (currentUserId.isNotBlank() && message.senderId == currentUserId) return@filter false
            if (isSyncedGroup) {
                val meta = data.messageMetaById[message.id]
                if (meta != null && meta.serverTimestampMs > 0L) {
                    if (currentUserId.isNotBlank() && meta.senderUserId == currentUserId) return@filter false
                    ChatTopicReadStatePolicy.isMessageAfterWatermark(
                        meta.serverTimestampMs,
                        message.id,
                        lastReadTs,
                        lastReadMsgId,
                    )
                } else if (lastReadLocalTs != null) {
                    ChatTopicReadStatePolicy.isMessageAfterWatermark(
                        message.timestamp,
                        message.id,
                        lastReadLocalTs,
                        lastReadMsgId,
                    )
                } else {
                    ChatTopicReadStatePolicy.isMessageAfterWatermark(
                        message.timestamp,
                        message.id,
                        lastReadTs,
                        lastReadMsgId,
                    )
                }
            } else {
                ChatTopicReadStatePolicy.isMessageAfterWatermark(
                    message.timestamp,
                    message.id,
                    lastReadTs,
                    lastReadMsgId,
                )
            }
        }
        val serverUnreadCount = if (isSyncedGroup) readState?.unreadCount ?: 0 else 0
        val unreadCount = maxOf(serverUnreadCount, localUnread.size)
        val firstUnreadMessageId = when {
            unreadCount == 0 -> null
            localUnread.isNotEmpty() -> localUnread.first().id
            else -> readState?.firstUnreadMessageId
        }
        return ChatTopicUnreadInfo(
            unreadCount = unreadCount,
            isMarkedUnread = isMarkedUnread,
            firstUnreadMessageId = firstUnreadMessageId,
        )
    }
}
