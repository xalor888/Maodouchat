package com.maodouchat.domain.conversation

import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus

object ChatTopicPolicy {
    const val DEFAULT_ICON_EMOJI = "💬"
    const val MAX_TITLE_LENGTH = 32
    const val MAX_TOPICS_PER_CHAT = 50
    const val MAX_ASSIGNMENTS_PER_CHAT = 2000
    private const val MAX_ICON_LENGTH = 16
    private const val MAX_REPLY_CHAIN_DEPTH = 64
    private val WHITESPACE_REGEX = Regex("\\s+")

    val ICON_CHOICES: List<String> = listOf(
        "💬",
        "📢",
        "📌",
        "❓",
        "💡",
        "🛠️",
        "🎉",
        "📋",
    )

    fun normalizeTitle(raw: String): String =
        raw.replace(WHITESPACE_REGEX, " ").trim()

    fun normalizeIcon(raw: String): String =
        raw.trim().take(MAX_ICON_LENGTH).ifEmpty { DEFAULT_ICON_EMOJI }

    fun isManagerRole(myMemberRole: String?): Boolean {
        val normalized = myMemberRole?.trim()?.uppercase().orEmpty()
        return normalized == "OWNER" || normalized == "ADMIN"
    }

    fun canManageTopics(isSyncedGroup: Boolean, myMemberRole: String?): Boolean =
        if (!isSyncedGroup) true else isManagerRole(myMemberRole)

    fun canAssignMessage(
        isSyncedGroup: Boolean,
        myMemberRole: String?,
        currentUserId: String,
        messageSenderId: String,
        isMuted: Boolean,
    ): Boolean {
        if (!isSyncedGroup) return true
        if (isManagerRole(myMemberRole)) return true
        return !isMuted && currentUserId.isNotBlank() && messageSenderId == currentUserId
    }

    fun canUnassignMessage(
        isSyncedGroup: Boolean,
        myMemberRole: String?,
        currentUserId: String,
        messageSenderId: String,
        isMuted: Boolean,
        topicIsClosed: Boolean,
    ): Boolean {
        if (!isSyncedGroup) return true
        if (isManagerRole(myMemberRole)) return true
        return !isMuted && !topicIsClosed && currentUserId.isNotBlank() && messageSenderId == currentUserId
    }

    fun canSelectTopic(
        isSyncedGroup: Boolean,
        myMemberRole: String?,
        topicIsClosed: Boolean,
    ): Boolean {
        if (!isSyncedGroup) return true
        if (isManagerRole(myMemberRole)) return true
        return !topicIsClosed
    }

    fun canSendInTopic(
        isSyncedGroup: Boolean,
        myMemberRole: String?,
        topicIsClosed: Boolean,
        isMuted: Boolean,
        isContactBlocked: Boolean = false,
    ): Boolean {
        if (isContactBlocked) return false
        if (!isSyncedGroup) return true
        if (isMuted) return false
        if (isManagerRole(myMemberRole)) return true
        return !topicIsClosed
    }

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
                title = cleanTitle.take(MAX_TITLE_LENGTH),
                iconEmoji = normalizeIcon(topic.iconEmoji),
            )
            if (normalizedTopics.size >= MAX_TOPICS_PER_CHAT) break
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
        val boundedEntries = if (filteredEntries.size > MAX_ASSIGNMENTS_PER_CHAT) {
            filteredEntries.takeLast(MAX_ASSIGNMENTS_PER_CHAT)
        } else {
            filteredEntries
        }
        val normalizedAssignments = LinkedHashMap<String, String>(boundedEntries.size)
        for ((messageId, topicId) in boundedEntries) {
            normalizedAssignments[messageId] = topicId
        }
        return ChatTopicStoreData(
            topics = sortTopics(normalizedTopics.values.toList()),
            messageTopicIds = normalizedAssignments,
        )
    }

    fun createTopic(
        data: ChatTopicStoreData,
        title: String,
        iconEmoji: String = DEFAULT_ICON_EMOJI,
        nowMs: Long,
        idGenerator: () -> String,
    ): ChatTopicMutationResult {
        val cleanData = normalizeData(data)
        val cleanTitle = normalizeTitle(title)
        if (cleanTitle.isEmpty()) {
            return ChatTopicMutationResult(cleanData, error = ChatTopicValidationError.BLANK_TITLE)
        }
        if (cleanTitle.length > MAX_TITLE_LENGTH) {
            return ChatTopicMutationResult(cleanData, error = ChatTopicValidationError.TITLE_TOO_LONG)
        }
        if (cleanData.topics.size >= MAX_TOPICS_PER_CHAT) {
            return ChatTopicMutationResult(cleanData, error = ChatTopicValidationError.LIMIT_REACHED)
        }
        if (cleanData.topics.any { it.title.equals(cleanTitle, ignoreCase = true) }) {
            return ChatTopicMutationResult(cleanData, error = ChatTopicValidationError.DUPLICATE_TITLE)
        }
        val existingIds = cleanData.topics.mapTo(HashSet()) { it.id }
        var candidateId = idGenerator().trim()
        if (candidateId.isEmpty() || candidateId in existingIds) {
            var suffix = 1
            val base = candidateId.ifEmpty { "topic_$nowMs" }
            while ("${base}_$suffix" in existingIds) {
                suffix++
            }
            candidateId = "${base}_$suffix"
        }
        val created = ChatTopic(
            id = candidateId,
            title = cleanTitle,
            iconEmoji = normalizeIcon(iconEmoji),
            isPinned = false,
            isClosed = false,
            createdAtMs = nowMs,
            updatedAtMs = nowMs,
        )
        val updatedData = cleanData.copy(
            topics = sortTopics(cleanData.topics + created),
        )
        return ChatTopicMutationResult(updatedData, topic = created)
    }

    fun updateTopic(
        data: ChatTopicStoreData,
        topicId: String,
        title: String,
        iconEmoji: String,
        nowMs: Long,
    ): ChatTopicMutationResult {
        val cleanData = normalizeData(data)
        val existing = cleanData.topics.firstOrNull { it.id == topicId }
            ?: return ChatTopicMutationResult(cleanData, error = ChatTopicValidationError.NOT_FOUND)
        val cleanTitle = normalizeTitle(title)
        if (cleanTitle.isEmpty()) {
            return ChatTopicMutationResult(cleanData, error = ChatTopicValidationError.BLANK_TITLE)
        }
        if (cleanTitle.length > MAX_TITLE_LENGTH) {
            return ChatTopicMutationResult(cleanData, error = ChatTopicValidationError.TITLE_TOO_LONG)
        }
        if (cleanData.topics.any { it.id != topicId && it.title.equals(cleanTitle, ignoreCase = true) }) {
            return ChatTopicMutationResult(cleanData, error = ChatTopicValidationError.DUPLICATE_TITLE)
        }
        val updated = existing.copy(
            title = cleanTitle,
            iconEmoji = normalizeIcon(iconEmoji),
            updatedAtMs = nowMs,
        )
        val updatedTopics = cleanData.topics.map { if (it.id == topicId) updated else it }
        return ChatTopicMutationResult(
            data = cleanData.copy(topics = sortTopics(updatedTopics)),
            topic = updated,
        )
    }

    fun togglePinned(
        data: ChatTopicStoreData,
        topicId: String,
        nowMs: Long,
    ): ChatTopicMutationResult {
        val cleanData = normalizeData(data)
        val existing = cleanData.topics.firstOrNull { it.id == topicId }
            ?: return ChatTopicMutationResult(cleanData, error = ChatTopicValidationError.NOT_FOUND)
        val updated = existing.copy(isPinned = !existing.isPinned, updatedAtMs = nowMs)
        val updatedTopics = cleanData.topics.map { if (it.id == topicId) updated else it }
        return ChatTopicMutationResult(
            data = cleanData.copy(topics = sortTopics(updatedTopics)),
            topic = updated,
        )
    }

    fun toggleClosed(
        data: ChatTopicStoreData,
        topicId: String,
        nowMs: Long,
    ): ChatTopicMutationResult {
        val cleanData = normalizeData(data)
        val existing = cleanData.topics.firstOrNull { it.id == topicId }
            ?: return ChatTopicMutationResult(cleanData, error = ChatTopicValidationError.NOT_FOUND)
        val updated = existing.copy(isClosed = !existing.isClosed, updatedAtMs = nowMs)
        val updatedTopics = cleanData.topics.map { if (it.id == topicId) updated else it }
        return ChatTopicMutationResult(
            data = cleanData.copy(topics = sortTopics(updatedTopics)),
            topic = updated,
        )
    }

    fun deleteTopic(
        data: ChatTopicStoreData,
        topicId: String,
    ): ChatTopicStoreData {
        val cleanData = normalizeData(data)
        val remainingTopics = cleanData.topics.filterNot { it.id == topicId }
        val remainingAssignments = cleanData.messageTopicIds.filterValues { it != topicId }
        return cleanData.copy(
            topics = remainingTopics,
            messageTopicIds = remainingAssignments,
        )
    }

    fun assignMessage(
        data: ChatTopicStoreData,
        messageId: String,
        topicId: String?,
        nowMs: Long,
    ): ChatTopicStoreData {
        val cleanData = normalizeData(data)
        val cleanMessageId = messageId.trim()
        if (cleanMessageId.isEmpty()) return cleanData
        val cleanTopicId = topicId?.trim().orEmpty()
        val updatedAssignments = LinkedHashMap(cleanData.messageTopicIds)
        if (cleanTopicId.isEmpty()) {
            updatedAssignments.remove(cleanMessageId)
            return cleanData.copy(messageTopicIds = updatedAssignments)
        }
        if (cleanData.topics.none { it.id == cleanTopicId }) return cleanData
        updatedAssignments.remove(cleanMessageId)
        updatedAssignments[cleanMessageId] = cleanTopicId
        while (updatedAssignments.size > MAX_ASSIGNMENTS_PER_CHAT) {
            val oldestKey = updatedAssignments.entries.first().key
            updatedAssignments.remove(oldestKey)
        }
        val updatedTopics = cleanData.topics.map { topic ->
            if (topic.id == cleanTopicId) topic.copy(updatedAtMs = nowMs) else topic
        }
        return cleanData.copy(
            topics = sortTopics(updatedTopics),
            messageTopicIds = updatedAssignments,
        )
    }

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
        currentUserId: String = "",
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

    fun summarizeTopics(
        data: ChatTopicStoreData,
        messages: List<Message>,
        previewOf: (Message) -> String,
    ): List<ChatTopicSummary> {
        val cleanData = normalizeData(data)
        if (cleanData.topics.isEmpty()) return emptyList()
        val grouped = HashMap<String, MutableList<Message>>()
        val resolved = resolveTopicsByMessageId(cleanData, messages)
        for (message in messages) {
            val topic = resolved[message.id] ?: continue
            grouped.getOrPut(topic.id) { ArrayList() }.add(message)
        }
        return cleanData.topics.map { topic ->
            val topicMessages = grouped[topic.id].orEmpty()
                .sortedWith(compareBy<Message> { it.timestamp }.thenBy { it.id })
            val latest = topicMessages.lastOrNull()
            ChatTopicSummary(
                topic = topic,
                messageCount = topicMessages.size,
                latestTimestampMs = latest?.timestamp,
                latestMessagePreview = latest?.let(previewOf)?.takeIf { it.isNotBlank() },
            )
        }
    }
}
