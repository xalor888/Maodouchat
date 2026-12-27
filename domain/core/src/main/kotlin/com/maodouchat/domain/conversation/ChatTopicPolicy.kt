package com.maodouchat.domain.conversation

import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType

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
        val cleanData = normalizeData(data)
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
        while (updatedAssignments.size > MAX_ASSIGNMENTS_PER_CHAT) {
            val oldestKey = updatedAssignments.entries.first().key
            updatedAssignments.remove(oldestKey)
        }
        val updatedTopics = cleanData.topics.map { topic ->
            if (topic.id == cleanTopicId) topic.copy(updatedAtMs = nowMs) else topic
        }
        val updatedMeta = cleanData.messageMetaById.filterKeys { it in updatedAssignments }
        return cleanData.copy(
            topics = sortTopics(updatedTopics),
            messageTopicIds = updatedAssignments,
            messageMetaById = updatedMeta,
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

    fun compareWatermark(
        timestampA: Long,
        messageIdA: String?,
        timestampB: Long,
        messageIdB: String?,
    ): Int {
        val tsCompare = timestampA.compareTo(timestampB)
        if (tsCompare != 0) return tsCompare
        return messageIdA.orEmpty().compareTo(messageIdB.orEmpty())
    }

    fun isMessageAfterWatermark(
        timestampMs: Long,
        messageId: String,
        lastReadTimestampMs: Long,
        lastReadMessageId: String?,
    ): Boolean {
        if (lastReadTimestampMs <= 0L && lastReadMessageId.isNullOrBlank()) return true
        return compareWatermark(timestampMs, messageId, lastReadTimestampMs, lastReadMessageId) > 0
    }

    fun mergeReadState(
        local: ChatTopicReadState?,
        remote: ChatTopicReadState?,
    ): ChatTopicReadState? {
        if (local == null) return remote
        if (remote == null) return local
        val watermarkCompare = compareWatermark(
            remote.lastReadTimestampMs,
            remote.lastReadMessageId,
            local.lastReadTimestampMs,
            local.lastReadMessageId,
        )
        val bestTimestampMs: Long
        val bestMessageId: String?
        if (watermarkCompare >= 0) {
            bestTimestampMs = remote.lastReadTimestampMs
            bestMessageId = remote.lastReadMessageId
        } else {
            bestTimestampMs = local.lastReadTimestampMs
            bestMessageId = local.lastReadMessageId
        }
        val useRemoteFlags = remote.updatedAtMs >= local.updatedAtMs || watermarkCompare > 0
        val markedUnread = if (useRemoteFlags) {
            if (watermarkCompare > 0 && remote.updatedAtMs < local.updatedAtMs) {
                false
            } else {
                remote.markedUnread
            }
        } else {
            local.markedUnread
        }
        val unreadCount = if (useRemoteFlags) {
            remote.unreadCount ?: local.unreadCount
        } else {
            local.unreadCount
        }
        val firstUnreadMessageId = if (useRemoteFlags) {
            if (unreadCount == 0) null else remote.firstUnreadMessageId ?: local.firstUnreadMessageId
        } else {
            if (unreadCount == 0) null else local.firstUnreadMessageId
        }
        return ChatTopicReadState(
            topicId = remote.topicId.ifBlank { local.topicId },
            lastReadMessageId = bestMessageId,
            lastReadTimestampMs = bestTimestampMs,
            markedUnread = markedUnread,
            unreadCount = unreadCount,
            firstUnreadMessageId = firstUnreadMessageId,
            updatedAtMs = maxOf(local.updatedAtMs, remote.updatedAtMs),
        )
    }

    fun mergeReadStates(
        local: Map<String, ChatTopicReadState>,
        remote: Map<String, ChatTopicReadState>,
        validTopicIds: Set<String>,
    ): Map<String, ChatTopicReadState> {
        val merged = LinkedHashMap<String, ChatTopicReadState>()
        for (topicId in validTopicIds) {
            val state = mergeReadState(local[topicId], remote[topicId]) ?: continue
            merged[topicId] = state
        }
        return merged
    }

    fun applyReadStateUpdate(
        data: ChatTopicStoreData,
        readState: ChatTopicReadState,
    ): ChatTopicStoreData {
        val cleanData = normalizeData(data)
        val cleanTopicId = readState.topicId.trim()
        if (cleanData.topics.none { it.id == cleanTopicId }) return cleanData
        val updated = LinkedHashMap(cleanData.readStates)
        val merged = mergeReadState(updated[cleanTopicId], readState.copy(topicId = cleanTopicId))
        if (merged != null) {
            updated[cleanTopicId] = merged
        }
        return cleanData.copy(readStates = updated)
    }

    fun replaceReadState(
        data: ChatTopicStoreData,
        readState: ChatTopicReadState,
    ): ChatTopicStoreData {
        val cleanData = normalizeData(data)
        val cleanTopicId = readState.topicId.trim()
        if (cleanData.topics.none { it.id == cleanTopicId }) return cleanData
        val updated = LinkedHashMap(cleanData.readStates)
        updated[cleanTopicId] = readState.copy(topicId = cleanTopicId)
        return cleanData.copy(readStates = updated)
    }

    fun markTopicReadLocal(
        data: ChatTopicStoreData,
        topicId: String,
        messageId: String?,
        timestampMs: Long,
        nowMs: Long,
        isSyncedGroup: Boolean = false,
        messages: List<Message> = emptyList(),
        currentUserId: String = "",
    ): ChatTopicStoreData {
        val cleanData = normalizeData(data)
        val cleanTopicId = topicId.trim()
        if (cleanData.topics.none { it.id == cleanTopicId }) return cleanData
        val existing = cleanData.readStates[cleanTopicId]
        val cleanMessageId = messageId?.trim()?.takeIf { it.isNotEmpty() }
        val targetTs = when {
            cleanMessageId != null && isSyncedGroup -> {
                cleanData.messageMetaById[cleanMessageId]?.serverTimestampMs?.takeIf { it > 0L }
                    ?: timestampMs.coerceAtLeast(0L)
            }
            else -> timestampMs.coerceAtLeast(0L)
        }
        val cmp = compareWatermark(
            targetTs,
            cleanMessageId,
            existing?.lastReadTimestampMs ?: 0L,
            existing?.lastReadMessageId,
        )
        val nextTs = if (cmp >= 0) targetTs else existing?.lastReadTimestampMs ?: 0L
        val nextMsgId = if (cmp >= 0) cleanMessageId else existing?.lastReadMessageId
        val nextMarkedUnread = if (cmp >= 0 || cleanMessageId == null) false else existing?.markedUnread == true
        val remainingUnread: Pair<Int, String?> = if (cleanMessageId == null) {
            0 to null
        } else {
            computeRemainingUnread(
                data = cleanData,
                topicId = cleanTopicId,
                lastReadTimestampMs = nextTs,
                lastReadMessageId = nextMsgId,
                isSyncedGroup = isSyncedGroup,
                messages = messages,
                currentUserId = currentUserId,
            )
        }
        val nextState = ChatTopicReadState(
            topicId = cleanTopicId,
            lastReadMessageId = nextMsgId,
            lastReadTimestampMs = nextTs,
            markedUnread = nextMarkedUnread,
            unreadCount = remainingUnread.first,
            firstUnreadMessageId = remainingUnread.second,
            updatedAtMs = maxOf(existing?.updatedAtMs ?: 0L, nowMs),
        )
        val updated = LinkedHashMap(cleanData.readStates)
        updated[cleanTopicId] = nextState
        return cleanData.copy(readStates = updated)
    }

    fun markTopicUnreadLocal(
        data: ChatTopicStoreData,
        topicId: String,
        nowMs: Long,
        messages: List<Message> = emptyList(),
        isSyncedGroup: Boolean = false,
    ): ChatTopicStoreData {
        val cleanData = normalizeData(data)
        val cleanTopicId = topicId.trim()
        if (cleanData.topics.none { it.id == cleanTopicId }) return cleanData
        val existing = cleanData.readStates[cleanTopicId]
        val fallbackWatermark = if (existing == null && messages.isNotEmpty()) {
            val topicMessages = messagesInTopic(cleanData, cleanTopicId, messages)
            val latest = topicMessages.lastOrNull()
            if (latest != null) {
                val latestTs = if (isSyncedGroup) {
                    cleanData.messageMetaById[latest.id]?.serverTimestampMs?.takeIf { it > 0L }
                        ?: latest.timestamp
                } else {
                    latest.timestamp
                }
                latest.id to latestTs
            } else {
                null to 0L
            }
        } else {
            existing?.lastReadMessageId to (existing?.lastReadTimestampMs ?: 0L)
        }
        val nextState = ChatTopicReadState(
            topicId = cleanTopicId,
            lastReadMessageId = fallbackWatermark.first,
            lastReadTimestampMs = fallbackWatermark.second.coerceAtLeast(0L),
            markedUnread = true,
            unreadCount = existing?.unreadCount ?: 0,
            firstUnreadMessageId = existing?.firstUnreadMessageId,
            updatedAtMs = maxOf(existing?.updatedAtMs ?: 0L, nowMs),
        )
        val updated = LinkedHashMap(cleanData.readStates)
        updated[cleanTopicId] = nextState
        return cleanData.copy(readStates = updated)
    }

    fun markAllTopicsReadLocal(
        data: ChatTopicStoreData,
        messages: List<Message>,
        currentUserId: String,
        nowMs: Long,
        isSyncedGroup: Boolean = false,
    ): ChatTopicStoreData {
        var current = normalizeData(data)
        for (topic in current.topics) {
            val topicMessages = messagesInTopic(current, topic.id, messages)
                .filter { it.status != MessageStatus.SENDING && it.status != MessageStatus.FAILED }
            val latest = topicMessages.lastOrNull()
            val latestServer = if (isSyncedGroup) {
                current.messageTopicIds.entries
                    .filter { it.value == topic.id }
                    .mapNotNull { (msgId, _) ->
                        val meta = current.messageMetaById[msgId] ?: return@mapNotNull null
                        if (meta.serverTimestampMs <= 0L) null else msgId to meta.serverTimestampMs
                    }
                    .maxWithOrNull(compareBy<Pair<String, Long>> { it.second }.thenBy { it.first })
            } else {
                null
            }
            val targetMsgId = latestServer?.first ?: latest?.id
            val targetTs = latestServer?.second ?: latest?.timestamp ?: 0L
            current = markTopicReadLocal(
                data = current,
                topicId = topic.id,
                messageId = targetMsgId,
                timestampMs = targetTs,
                nowMs = nowMs,
                isSyncedGroup = isSyncedGroup,
                messages = messages,
                currentUserId = currentUserId,
            )
        }
        return current
    }

    fun unreadInfoForTopic(
        data: ChatTopicStoreData,
        topicId: String,
        messages: List<Message>,
        currentUserId: String = "",
        isSyncedGroup: Boolean = false,
    ): ChatTopicUnreadInfo {
        val cleanData = normalizeData(data)
        val cleanTopicId = topicId.trim()
        if (cleanTopicId.isEmpty() || cleanData.topics.none { it.id == cleanTopicId }) {
            return ChatTopicUnreadInfo()
        }
        val messagesById = messages.associateBy { it.id }
        val topicMessages = messagesInTopic(cleanData, cleanTopicId, messages)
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

    private fun computeRemainingUnread(
        data: ChatTopicStoreData,
        topicId: String,
        lastReadTimestampMs: Long,
        lastReadMessageId: String?,
        isSyncedGroup: Boolean,
        messages: List<Message>,
        currentUserId: String,
    ): Pair<Int, String?> {
        val serverCandidates = if (isSyncedGroup) {
            data.messageTopicIds.entries
                .filter { it.value == topicId }
                .mapNotNull { (msgId, _) ->
                    val meta = data.messageMetaById[msgId] ?: return@mapNotNull null
                    if (meta.serverTimestampMs <= 0L) return@mapNotNull null
                    if (currentUserId.isNotBlank() && meta.senderUserId == currentUserId) return@mapNotNull null
                    if (!isMessageAfterWatermark(meta.serverTimestampMs, msgId, lastReadTimestampMs, lastReadMessageId)) {
                        return@mapNotNull null
                    }
                    msgId to meta.serverTimestampMs
                }
                .sortedWith(compareBy<Pair<String, Long>> { it.second }.thenBy { it.first })
        } else {
            emptyList()
        }
        val localMessages = if (messages.isNotEmpty()) {
            messagesInTopic(data, topicId, messages).filter { msg ->
                (currentUserId.isBlank() || msg.senderId != currentUserId) &&
                    msg.type != MessageType.SK_DIST &&
                    msg.status != MessageStatus.SENDING &&
                    msg.status != MessageStatus.FAILED &&
                    isMessageAfterWatermark(
                        timestampMs = if (isSyncedGroup) {
                            data.messageMetaById[msg.id]?.serverTimestampMs?.takeIf { it > 0L } ?: msg.timestamp
                        } else {
                            msg.timestamp
                        },
                        messageId = msg.id,
                        lastReadTimestampMs = lastReadTimestampMs,
                        lastReadMessageId = lastReadMessageId,
                    )
            }
        } else {
            emptyList()
        }
        if (serverCandidates.isNotEmpty() && serverCandidates.size >= localMessages.size) {
            return serverCandidates.size to serverCandidates.first().first
        }
        return localMessages.size to localMessages.firstOrNull()?.id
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
                    isMessageAfterWatermark(meta.serverTimestampMs, message.id, lastReadTs, lastReadMsgId)
                } else if (lastReadLocalTs != null) {
                    isMessageAfterWatermark(message.timestamp, message.id, lastReadLocalTs, lastReadMsgId)
                } else {
                    isMessageAfterWatermark(message.timestamp, message.id, lastReadTs, lastReadMsgId)
                }
            } else {
                isMessageAfterWatermark(message.timestamp, message.id, lastReadTs, lastReadMsgId)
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

    fun summarizeTopics(
        data: ChatTopicStoreData,
        messages: List<Message>,
        previewOf: (Message) -> String,
    ): List<ChatTopicSummary> = summarizeTopics(
        data = data,
        messages = messages,
        previewOf = previewOf,
        currentUserId = "",
        isSyncedGroup = false,
    )

    fun summarizeTopics(
        data: ChatTopicStoreData,
        messages: List<Message>,
        previewOf: (Message) -> String,
        currentUserId: String,
        isSyncedGroup: Boolean = false,
    ): List<ChatTopicSummary> {
        val cleanData = normalizeData(data)
        if (cleanData.topics.isEmpty()) return emptyList()
        val grouped = HashMap<String, MutableList<Message>>()
        val resolved = resolveTopicsByMessageId(cleanData, messages)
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
}
