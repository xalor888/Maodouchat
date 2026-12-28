package com.maodouchat.domain.conversation

internal object ChatTopicNormalization {
    private const val MAX_ICON_LENGTH = 16
    private val WHITESPACE_REGEX = Regex("\\s+")

    fun normalizeTitle(raw: String): String =
        raw.replace(WHITESPACE_REGEX, " ").trim()

    fun normalizeIcon(raw: String): String =
        raw.trim().take(MAX_ICON_LENGTH).ifEmpty { ChatTopicPolicy.DEFAULT_ICON_EMOJI }

    fun sortTopics(topics: List<ChatTopic>): List<ChatTopic> =
        topics.sortedWith(
            compareByDescending<ChatTopic> { it.isPinned }
                .thenByDescending { it.updatedAtMs }
                .thenBy { it.title.lowercase() }
                .thenBy { it.id },
        )

    fun normalizeData(data: ChatTopicStoreData): ChatTopicStoreData {
        val normalizedTopics = LinkedHashMap<String, ChatTopic>()
        for (topic in data.topics) {
            val cleanId = topic.id.trim()
            val cleanTitle = normalizeTitle(topic.title)
            if (cleanId.isEmpty() || cleanTitle.isEmpty()) continue
            if (cleanId in normalizedTopics) continue
            normalizedTopics[cleanId] = topic.copy(
                id = cleanId,
                title = cleanTitle.take(ChatTopicPolicy.MAX_TITLE_LENGTH),
                iconEmoji = normalizeIcon(topic.iconEmoji),
            )
            if (normalizedTopics.size >= ChatTopicPolicy.MAX_TOPICS_PER_CHAT) break
        }

        val validTopicIds = normalizedTopics.keys
        val filteredEntries = data.messageTopicIds.entries
            .mapNotNull { (messageId, topicId) ->
                val cleanMessageId = messageId.trim()
                val cleanTopicId = topicId.trim()
                if (cleanMessageId.isEmpty() || cleanTopicId !in validTopicIds) {
                    null
                } else {
                    cleanMessageId to cleanTopicId
                }
            }
        val boundedEntries = if (filteredEntries.size > ChatTopicPolicy.MAX_ASSIGNMENTS_PER_CHAT) {
            filteredEntries.takeLast(ChatTopicPolicy.MAX_ASSIGNMENTS_PER_CHAT)
        } else {
            filteredEntries
        }
        val normalizedAssignments = LinkedHashMap<String, String>(boundedEntries.size)
        for ((messageId, topicId) in boundedEntries) {
            normalizedAssignments[messageId] = topicId
        }
        val normalizedMeta = LinkedHashMap<String, ChatTopicMessageMeta>()
        for ((messageId, meta) in data.messageMetaById) {
            val cleanMessageId = messageId.trim()
            if (cleanMessageId !in normalizedAssignments) continue
            val cleanSender = meta.senderUserId.trim()
            val cleanTs = meta.serverTimestampMs.coerceAtLeast(0L)
            if (cleanSender.isNotEmpty() || cleanTs > 0L) {
                normalizedMeta[cleanMessageId] = ChatTopicMessageMeta(
                    senderUserId = cleanSender,
                    serverTimestampMs = cleanTs,
                )
            }
        }
        val normalizedReadStates = LinkedHashMap<String, ChatTopicReadState>()
        for ((topicIdKey, state) in data.readStates) {
            val cleanTopicId = state.topicId.trim().ifEmpty { topicIdKey.trim() }
            if (cleanTopicId !in validTopicIds) continue
            normalizedReadStates[cleanTopicId] = ChatTopicReadState(
                topicId = cleanTopicId,
                lastReadMessageId = state.lastReadMessageId?.trim()?.takeIf { it.isNotEmpty() },
                lastReadTimestampMs = state.lastReadTimestampMs.coerceAtLeast(0L),
                markedUnread = state.markedUnread,
                unreadCount = state.unreadCount?.coerceAtLeast(0),
                firstUnreadMessageId = state.firstUnreadMessageId?.trim()?.takeIf { it.isNotEmpty() },
                updatedAtMs = state.updatedAtMs.coerceAtLeast(0L),
            )
        }
        return ChatTopicStoreData(
            topics = sortTopics(normalizedTopics.values.toList()),
            messageTopicIds = normalizedAssignments,
            messageMetaById = normalizedMeta,
            readStates = normalizedReadStates,
        )
    }
}
