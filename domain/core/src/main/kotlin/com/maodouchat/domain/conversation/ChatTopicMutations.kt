package com.maodouchat.domain.conversation

internal object ChatTopicMutations {
    fun createTopic(
        data: ChatTopicStoreData,
        title: String,
        iconEmoji: String,
        nowMs: Long,
        idGenerator: () -> String,
    ): ChatTopicMutationResult {
        val cleanData = ChatTopicNormalization.normalizeData(data)
        val cleanTitle = ChatTopicNormalization.normalizeTitle(title)
        if (cleanTitle.isEmpty()) {
            return ChatTopicMutationResult(cleanData, error = ChatTopicValidationError.BLANK_TITLE)
        }
        if (cleanTitle.length > ChatTopicPolicy.MAX_TITLE_LENGTH) {
            return ChatTopicMutationResult(cleanData, error = ChatTopicValidationError.TITLE_TOO_LONG)
        }
        if (cleanData.topics.size >= ChatTopicPolicy.MAX_TOPICS_PER_CHAT) {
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
            iconEmoji = ChatTopicNormalization.normalizeIcon(iconEmoji),
            isPinned = false,
            isClosed = false,
            createdAtMs = nowMs,
            updatedAtMs = nowMs,
        )
        val updatedData = cleanData.copy(
            topics = ChatTopicNormalization.sortTopics(cleanData.topics + created),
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
        val cleanData = ChatTopicNormalization.normalizeData(data)
        val existing = cleanData.topics.firstOrNull { it.id == topicId }
            ?: return ChatTopicMutationResult(cleanData, error = ChatTopicValidationError.NOT_FOUND)
        val cleanTitle = ChatTopicNormalization.normalizeTitle(title)
        if (cleanTitle.isEmpty()) {
            return ChatTopicMutationResult(cleanData, error = ChatTopicValidationError.BLANK_TITLE)
        }
        if (cleanTitle.length > ChatTopicPolicy.MAX_TITLE_LENGTH) {
            return ChatTopicMutationResult(cleanData, error = ChatTopicValidationError.TITLE_TOO_LONG)
        }
        if (cleanData.topics.any { it.id != topicId && it.title.equals(cleanTitle, ignoreCase = true) }) {
            return ChatTopicMutationResult(cleanData, error = ChatTopicValidationError.DUPLICATE_TITLE)
        }
        val updated = existing.copy(
            title = cleanTitle,
            iconEmoji = ChatTopicNormalization.normalizeIcon(iconEmoji),
            updatedAtMs = nowMs,
        )
        val updatedTopics = cleanData.topics.map { if (it.id == topicId) updated else it }
        return ChatTopicMutationResult(
            data = cleanData.copy(topics = ChatTopicNormalization.sortTopics(updatedTopics)),
            topic = updated,
        )
    }

    fun togglePinned(
        data: ChatTopicStoreData,
        topicId: String,
        nowMs: Long,
    ): ChatTopicMutationResult {
        val cleanData = ChatTopicNormalization.normalizeData(data)
        val existing = cleanData.topics.firstOrNull { it.id == topicId }
            ?: return ChatTopicMutationResult(cleanData, error = ChatTopicValidationError.NOT_FOUND)
        val updated = existing.copy(isPinned = !existing.isPinned, updatedAtMs = nowMs)
        val updatedTopics = cleanData.topics.map { if (it.id == topicId) updated else it }
        return ChatTopicMutationResult(
            data = cleanData.copy(topics = ChatTopicNormalization.sortTopics(updatedTopics)),
            topic = updated,
        )
    }

    fun toggleClosed(
        data: ChatTopicStoreData,
        topicId: String,
        nowMs: Long,
    ): ChatTopicMutationResult {
        val cleanData = ChatTopicNormalization.normalizeData(data)
        val existing = cleanData.topics.firstOrNull { it.id == topicId }
            ?: return ChatTopicMutationResult(cleanData, error = ChatTopicValidationError.NOT_FOUND)
        val updated = existing.copy(isClosed = !existing.isClosed, updatedAtMs = nowMs)
        val updatedTopics = cleanData.topics.map { if (it.id == topicId) updated else it }
        return ChatTopicMutationResult(
            data = cleanData.copy(topics = ChatTopicNormalization.sortTopics(updatedTopics)),
            topic = updated,
        )
    }

    fun deleteTopic(
        data: ChatTopicStoreData,
        topicId: String,
    ): ChatTopicStoreData {
        val cleanData = ChatTopicNormalization.normalizeData(data)
        val remainingTopics = cleanData.topics.filterNot { it.id == topicId }
        val remainingAssignments = cleanData.messageTopicIds.filterValues { it != topicId }
        val remainingMeta = cleanData.messageMetaById.filterKeys { it in remainingAssignments }
        val remainingReadStates = cleanData.readStates.filterKeys { it != topicId }
        return cleanData.copy(
            topics = remainingTopics,
            messageTopicIds = remainingAssignments,
            messageMetaById = remainingMeta,
            readStates = remainingReadStates,
        )
    }

    fun assignMessage(
        data: ChatTopicStoreData,
        messageId: String,
        topicId: String?,
        nowMs: Long,
    ): ChatTopicStoreData {
        val cleanData = ChatTopicNormalization.normalizeData(data)
        val cleanMessageId = messageId.trim()
        if (cleanMessageId.isEmpty()) return cleanData
        val cleanTopicId = topicId?.trim().orEmpty()
        val updatedAssignments = LinkedHashMap(cleanData.messageTopicIds)
        if (cleanTopicId.isEmpty()) {
            updatedAssignments.remove(cleanMessageId)
            val updatedMeta = cleanData.messageMetaById.filterKeys { it != cleanMessageId }
            return cleanData.copy(
                messageTopicIds = updatedAssignments,
                messageMetaById = updatedMeta,
            )
        }
        if (cleanData.topics.none { it.id == cleanTopicId }) return cleanData
        updatedAssignments.remove(cleanMessageId)
        updatedAssignments[cleanMessageId] = cleanTopicId
        while (updatedAssignments.size > ChatTopicPolicy.MAX_ASSIGNMENTS_PER_CHAT) {
            val oldestKey = updatedAssignments.entries.first().key
            updatedAssignments.remove(oldestKey)
        }
        val updatedTopics = cleanData.topics.map { topic ->
            if (topic.id == cleanTopicId) topic.copy(updatedAtMs = nowMs) else topic
        }
        val updatedMeta = cleanData.messageMetaById.filterKeys { it in updatedAssignments }
        return cleanData.copy(
            topics = ChatTopicNormalization.sortTopics(updatedTopics),
            messageTopicIds = updatedAssignments,
            messageMetaById = updatedMeta,
        )
    }
}
