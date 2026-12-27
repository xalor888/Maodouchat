package com.maodouchat.server.repository

import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.ChatTopicMessages
import com.maodouchat.server.db.ChatTopicReadStates
import com.maodouchat.server.db.ChatTopics
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.messaging.v2.MessagingV2RecordClass
import com.maodouchat.server.model.ChatTopicAssignmentDto
import com.maodouchat.server.model.ChatTopicDto
import com.maodouchat.server.model.ChatTopicReadStateDto
import com.maodouchat.server.model.ChatTopicsSnapshotResponse
import com.maodouchat.server.model.ChatType
import com.maodouchat.server.service.isUniqueViolation
import org.jetbrains.exposed.exceptions.ExposedSQLException
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import java.util.Locale
import java.util.UUID

sealed interface ChatTopicError {
    data object ChatNotFound : ChatTopicError
    data object NotGroup : ChatTopicError
    data object Forbidden : ChatTopicError
    data object Muted : ChatTopicError
    data object TopicClosed : ChatTopicError
    data object BlankTitle : ChatTopicError
    data object TitleTooLong : ChatTopicError
    data object DuplicateTitle : ChatTopicError
    data object LimitReached : ChatTopicError
    data object AssignmentLimitReached : ChatTopicError
    data object NotFound : ChatTopicError
    data object MessageNotFound : ChatTopicError
}

sealed interface ChatTopicListResult {
    data class Loaded(val snapshot: ChatTopicsSnapshotResponse) : ChatTopicListResult
    data class Failed(val error: ChatTopicError) : ChatTopicListResult
}

sealed interface ChatTopicMutateResult {
    data class Saved(
        val topic: ChatTopicDto,
        val recipientUserIds: List<String>,
    ) : ChatTopicMutateResult

    data class Failed(val error: ChatTopicError) : ChatTopicMutateResult
}

sealed interface ChatTopicDeleteResult {
    data class Deleted(
        val chatId: String,
        val topicId: String,
        val deleted: Boolean,
        val recipientUserIds: List<String>,
    ) : ChatTopicDeleteResult

    data class Failed(val error: ChatTopicError) : ChatTopicDeleteResult
}

sealed interface ChatTopicAssignResult {
    data class Updated(
        val chatId: String,
        val messageId: String,
        val topicId: String?,
        val updatedAtMs: Long,
        val changed: Boolean,
        val recipientUserIds: List<String>,
    ) : ChatTopicAssignResult

    data class Failed(val error: ChatTopicError) : ChatTopicAssignResult
}

sealed interface ChatTopicReadStateResult {
    data class Updated(
        val chatId: String,
        val readState: ChatTopicReadStateDto,
        val changed: Boolean,
    ) : ChatTopicReadStateResult

    data class Failed(val error: ChatTopicError) : ChatTopicReadStateResult
}

sealed interface ChatTopicReadAllResult {
    data class Updated(
        val chatId: String,
        val readStates: List<ChatTopicReadStateDto>,
        val changedCount: Int,
    ) : ChatTopicReadAllResult

    data class Failed(val error: ChatTopicError) : ChatTopicReadAllResult
}

class ChatTopicRepository(
    private val clock: () -> Long = System::currentTimeMillis,
    private val idGenerator: () -> String = { "topic_${UUID.randomUUID().toString().replace("-", "")}" },
) {

    suspend fun listTopics(chatId: String, actorId: String): ChatTopicListResult = serverTransaction {
        val now = clock()
        val access = resolveGroupAccessInTx(chatId, actorId, now, lockChat = false)
            ?: return@serverTransaction ChatTopicListResult.Failed(ChatTopicError.ChatNotFound)
        if (access is GroupAccess.Error) {
            return@serverTransaction ChatTopicListResult.Failed(access.error)
        }
        val member = access as GroupAccess.Member
        val topics = ChatTopics.selectAll()
            .where { ChatTopics.chatId eq chatId }
            .orderBy(
                ChatTopics.isPinned to SortOrder.DESC,
                ChatTopics.updatedAt to SortOrder.DESC,
                ChatTopics.id to SortOrder.ASC,
            )
            .map(::toTopicDto)
            .sortedWith(
                compareByDescending<ChatTopicDto> { it.isPinned }
                    .thenByDescending { it.updatedAtMs }
                    .thenBy { it.title.lowercase(Locale.ROOT) }
                    .thenBy { it.id },
            )
        val validTopicIds = topics.mapTo(HashSet()) { it.id }
        val assignmentRows = ChatTopicMessages.selectAll()
            .where { ChatTopicMessages.chatId eq chatId }
            .orderBy(
                ChatTopicMessages.assignedAt to SortOrder.ASC,
                ChatTopicMessages.messageId to SortOrder.ASC,
            )
            .filter { it[ChatTopicMessages.topicId] in validTopicIds }
        val messageMetaById = loadMessageMetadataByIdsInTx(
            chatId = chatId,
            messageIds = assignmentRows.map { it[ChatTopicMessages.messageId] },
        )
        val assignments = assignmentRows.map { row ->
            val messageId = row[ChatTopicMessages.messageId]
            val meta = messageMetaById[messageId]
            ChatTopicAssignmentDto(
                messageId = messageId,
                topicId = row[ChatTopicMessages.topicId],
                assignedBy = row[ChatTopicMessages.assignedBy],
                assignedAtMs = row[ChatTopicMessages.assignedAt],
                senderUserId = meta?.senderUserId.orEmpty(),
                serverTimestampMs = meta?.serverTimestampMs ?: 0L,
            )
        }
        val messagesByTopic = HashMap<String, MutableList<MessageMeta>>()
        for (row in assignmentRows) {
            val topicId = row[ChatTopicMessages.topicId]
            val meta = messageMetaById[row[ChatTopicMessages.messageId]] ?: continue
            messagesByTopic.getOrPut(topicId) { ArrayList() }.add(meta)
        }
        val storedReadStatesByTopic = ChatTopicReadStates.selectAll()
            .where { (ChatTopicReadStates.chatId eq chatId) and (ChatTopicReadStates.userId eq actorId) }
            .associateBy { it[ChatTopicReadStates.topicId] }
        val readStates = topics.map { topic ->
            val stored = storedReadStatesByTopic[topic.id]?.toStoredReadState()
            buildTopicReadStateDto(
                topicId = topic.id,
                actorId = actorId,
                stored = stored,
                topicMessages = messagesByTopic[topic.id].orEmpty(),
            )
        }
        ChatTopicListResult.Loaded(
            ChatTopicsSnapshotResponse(
                chatId = chatId,
                topics = topics,
                assignments = assignments,
                readStates = readStates,
                canManageTopics = member.isManager,
                canAssignOwnMessages = member.isManager || !member.isMuted,
                serverTimeMs = now,
            ),
        )
    }

    suspend fun createTopic(
        chatId: String,
        actorId: String,
        title: String,
        iconEmoji: String = DEFAULT_ICON_EMOJI,
    ): ChatTopicMutateResult {
        val cleanTitle = normalizeTitle(title)
        if (cleanTitle.isEmpty()) return ChatTopicMutateResult.Failed(ChatTopicError.BlankTitle)
        if (cleanTitle.length > MAX_TITLE_LENGTH) return ChatTopicMutateResult.Failed(ChatTopicError.TitleTooLong)
        val normalizedTitle = normalizeTitleKey(cleanTitle)
        val cleanIcon = normalizeIcon(iconEmoji)
        val now = clock()
        return try {
            serverTransaction {
                val access = resolveGroupAccessInTx(chatId, actorId, now, lockChat = true)
                    ?: return@serverTransaction ChatTopicMutateResult.Failed(ChatTopicError.ChatNotFound)
                if (access is GroupAccess.Error) {
                    return@serverTransaction ChatTopicMutateResult.Failed(access.error)
                }
                val member = access as GroupAccess.Member
                if (!member.isManager) {
                    return@serverTransaction ChatTopicMutateResult.Failed(ChatTopicError.Forbidden)
                }
                val existingCount = ChatTopics.select(ChatTopics.id)
                    .where { ChatTopics.chatId eq chatId }
                    .count()
                if (existingCount >= MAX_TOPICS_PER_CHAT) {
                    return@serverTransaction ChatTopicMutateResult.Failed(ChatTopicError.LimitReached)
                }
                val duplicateExists = ChatTopics.select(ChatTopics.id)
                    .where {
                        (ChatTopics.chatId eq chatId) and (ChatTopics.titleNormalized eq normalizedTitle)
                    }
                    .limit(1)
                    .any()
                if (duplicateExists) {
                    return@serverTransaction ChatTopicMutateResult.Failed(ChatTopicError.DuplicateTitle)
                }
                val topicId = idGenerator()
                ChatTopics.insert {
                    it[id] = topicId
                    it[ChatTopics.chatId] = chatId
                    it[ChatTopics.title] = cleanTitle
                    it[ChatTopics.titleNormalized] = normalizedTitle
                    it[ChatTopics.iconEmoji] = cleanIcon
                    it[isPinned] = false
                    it[isClosed] = false
                    it[createdBy] = actorId
                    it[createdAt] = now
                    it[updatedAt] = now
                }
                val created = ChatTopicDto(
                    id = topicId,
                    chatId = chatId,
                    title = cleanTitle,
                    iconEmoji = cleanIcon,
                    isPinned = false,
                    isClosed = false,
                    createdBy = actorId,
                    createdAtMs = now,
                    updatedAtMs = now,
                )
                ChatTopicMutateResult.Saved(
                    topic = created,
                    recipientUserIds = participantIdsInTx(chatId),
                )
            }
        } catch (conflict: ExposedSQLException) {
            if (isUniqueViolation(conflict)) {
                ChatTopicMutateResult.Failed(ChatTopicError.DuplicateTitle)
            } else {
                throw conflict
            }
        }
    }

    suspend fun updateTopic(
        chatId: String,
        topicId: String,
        actorId: String,
        title: String? = null,
        iconEmoji: String? = null,
        isPinned: Boolean? = null,
        isClosed: Boolean? = null,
    ): ChatTopicMutateResult {
        val cleanTitle = title?.let(::normalizeTitle)
        if (cleanTitle != null) {
            if (cleanTitle.isEmpty()) return ChatTopicMutateResult.Failed(ChatTopicError.BlankTitle)
            if (cleanTitle.length > MAX_TITLE_LENGTH) return ChatTopicMutateResult.Failed(ChatTopicError.TitleTooLong)
        }
        val cleanIcon = iconEmoji?.let(::normalizeIcon)
        val now = clock()
        return try {
            serverTransaction {
                val access = resolveGroupAccessInTx(chatId, actorId, now, lockChat = true)
                    ?: return@serverTransaction ChatTopicMutateResult.Failed(ChatTopicError.ChatNotFound)
                if (access is GroupAccess.Error) {
                    return@serverTransaction ChatTopicMutateResult.Failed(access.error)
                }
                val member = access as GroupAccess.Member
                if (!member.isManager) {
                    return@serverTransaction ChatTopicMutateResult.Failed(ChatTopicError.Forbidden)
                }
                val existing = ChatTopics.selectAll()
                    .where { (ChatTopics.id eq topicId) and (ChatTopics.chatId eq chatId) }
                    .forUpdate()
                    .firstOrNull()
                    ?: return@serverTransaction ChatTopicMutateResult.Failed(ChatTopicError.NotFound)
                val nextTitle = cleanTitle ?: existing[ChatTopics.title]
                val nextTitleKey = normalizeTitleKey(nextTitle)
                if (nextTitleKey != existing[ChatTopics.titleNormalized]) {
                    val duplicateExists = ChatTopics.select(ChatTopics.id)
                        .where {
                            (ChatTopics.chatId eq chatId) and
                                (ChatTopics.titleNormalized eq nextTitleKey) and
                                (ChatTopics.id neq topicId)
                        }
                        .limit(1)
                        .any()
                    if (duplicateExists) {
                        return@serverTransaction ChatTopicMutateResult.Failed(ChatTopicError.DuplicateTitle)
                    }
                }
                val nextIcon = cleanIcon ?: existing[ChatTopics.iconEmoji]
                val nextPinned = isPinned ?: existing[ChatTopics.isPinned]
                val nextClosed = isClosed ?: existing[ChatTopics.isClosed]
                val nextUpdatedAt = maxOf(now, existing[ChatTopics.updatedAt])
                ChatTopics.update({ (ChatTopics.id eq topicId) and (ChatTopics.chatId eq chatId) }) {
                    it[ChatTopics.title] = nextTitle
                    it[ChatTopics.titleNormalized] = nextTitleKey
                    it[ChatTopics.iconEmoji] = nextIcon
                    it[ChatTopics.isPinned] = nextPinned
                    it[ChatTopics.isClosed] = nextClosed
                    it[ChatTopics.updatedAt] = nextUpdatedAt
                }
                val updated = ChatTopicDto(
                    id = existing[ChatTopics.id],
                    chatId = chatId,
                    title = nextTitle,
                    iconEmoji = nextIcon,
                    isPinned = nextPinned,
                    isClosed = nextClosed,
                    createdBy = existing[ChatTopics.createdBy],
                    createdAtMs = existing[ChatTopics.createdAt],
                    updatedAtMs = nextUpdatedAt,
                )
                ChatTopicMutateResult.Saved(
                    topic = updated,
                    recipientUserIds = participantIdsInTx(chatId),
                )
            }
        } catch (conflict: ExposedSQLException) {
            if (isUniqueViolation(conflict)) {
                ChatTopicMutateResult.Failed(ChatTopicError.DuplicateTitle)
            } else {
                throw conflict
            }
        }
    }

    suspend fun deleteTopic(
        chatId: String,
        topicId: String,
        actorId: String,
    ): ChatTopicDeleteResult = serverTransaction {
        val now = clock()
        val access = resolveGroupAccessInTx(chatId, actorId, now, lockChat = true)
            ?: return@serverTransaction ChatTopicDeleteResult.Failed(ChatTopicError.ChatNotFound)
        if (access is GroupAccess.Error) {
            return@serverTransaction ChatTopicDeleteResult.Failed(access.error)
        }
        val member = access as GroupAccess.Member
        if (!member.isManager) {
            return@serverTransaction ChatTopicDeleteResult.Failed(ChatTopicError.Forbidden)
        }
        val existing = ChatTopics.select(ChatTopics.id)
            .where { (ChatTopics.id eq topicId) and (ChatTopics.chatId eq chatId) }
            .limit(1)
            .firstOrNull()
            ?: return@serverTransaction ChatTopicDeleteResult.Failed(ChatTopicError.NotFound)
        val resolvedId = existing[ChatTopics.id]
        ChatTopicReadStates.deleteWhere {
            (ChatTopicReadStates.chatId eq chatId) and (ChatTopicReadStates.topicId eq resolvedId)
        }
        ChatTopicMessages.deleteWhere {
            (ChatTopicMessages.chatId eq chatId) and (ChatTopicMessages.topicId eq resolvedId)
        }
        val removed = ChatTopics.deleteWhere {
            (ChatTopics.chatId eq chatId) and (ChatTopics.id eq resolvedId)
        }
        ChatTopicDeleteResult.Deleted(
            chatId = chatId,
            topicId = resolvedId,
            deleted = removed > 0,
            recipientUserIds = participantIdsInTx(chatId),
        )
    }

    suspend fun assignMessage(
        chatId: String,
        messageId: String,
        topicId: String?,
        actorId: String,
    ): ChatTopicAssignResult {
        val cleanMessageId = messageId.trim()
        if (cleanMessageId.isEmpty()) return ChatTopicAssignResult.Failed(ChatTopicError.MessageNotFound)
        val cleanTopicId = topicId?.trim()?.takeIf { it.isNotEmpty() }
        val now = clock()
        return try {
            assignMessageInTx(chatId, cleanMessageId, cleanTopicId, actorId, now)
        } catch (conflict: ExposedSQLException) {
            if (!isUniqueViolation(conflict)) throw conflict
            assignMessageInTx(chatId, cleanMessageId, cleanTopicId, actorId, now)
        }
    }

    private suspend fun assignMessageInTx(
        chatId: String,
        messageId: String,
        topicId: String?,
        actorId: String,
        now: Long,
    ): ChatTopicAssignResult = serverTransaction {
        val access = resolveGroupAccessInTx(chatId, actorId, now, lockChat = true)
            ?: return@serverTransaction ChatTopicAssignResult.Failed(ChatTopicError.ChatNotFound)
        if (access is GroupAccess.Error) {
            return@serverTransaction ChatTopicAssignResult.Failed(access.error)
        }
        val member = access as GroupAccess.Member
        if (!member.isManager && member.isMuted) {
            return@serverTransaction ChatTopicAssignResult.Failed(ChatTopicError.Muted)
        }
        val existingAssignment = ChatTopicMessages.selectAll()
            .where { (ChatTopicMessages.chatId eq chatId) and (ChatTopicMessages.messageId eq messageId) }
            .firstOrNull()

        if (topicId == null) {
            if (!member.isManager) {
                val msgRow = findChatMessageMetadataInTx(chatId, messageId)
                    ?: return@serverTransaction ChatTopicAssignResult.Failed(ChatTopicError.MessageNotFound)
                if (msgRow[MessagingV2Messages.senderUserId] != actorId) {
                    return@serverTransaction ChatTopicAssignResult.Failed(ChatTopicError.Forbidden)
                }
                if (existingAssignment != null) {
                    val currentTopic = ChatTopics.select(ChatTopics.isClosed)
                        .where {
                            (ChatTopics.id eq existingAssignment[ChatTopicMessages.topicId]) and
                                (ChatTopics.chatId eq chatId)
                        }
                        .firstOrNull()
                    if (currentTopic?.get(ChatTopics.isClosed) == true) {
                        return@serverTransaction ChatTopicAssignResult.Failed(ChatTopicError.TopicClosed)
                    }
                }
            }
            val removed = ChatTopicMessages.deleteWhere {
                (ChatTopicMessages.chatId eq chatId) and (ChatTopicMessages.messageId eq messageId)
            }
            return@serverTransaction ChatTopicAssignResult.Updated(
                chatId = chatId,
                messageId = messageId,
                topicId = null,
                updatedAtMs = now,
                changed = removed > 0,
                recipientUserIds = if (removed > 0) participantIdsInTx(chatId) else emptyList(),
            )
        }

        val targetTopic = ChatTopics.select(ChatTopics.id, ChatTopics.isClosed, ChatTopics.updatedAt)
            .where { (ChatTopics.id eq topicId) and (ChatTopics.chatId eq chatId) }
            .firstOrNull()
            ?: return@serverTransaction ChatTopicAssignResult.Failed(ChatTopicError.NotFound)

        val msgRow = findChatMessageMetadataInTx(chatId, messageId)
            ?: return@serverTransaction ChatTopicAssignResult.Failed(ChatTopicError.MessageNotFound)

        if (!member.isManager) {
            if (msgRow[MessagingV2Messages.senderUserId] != actorId) {
                return@serverTransaction ChatTopicAssignResult.Failed(ChatTopicError.Forbidden)
            }
            if (targetTopic[ChatTopics.isClosed]) {
                return@serverTransaction ChatTopicAssignResult.Failed(ChatTopicError.TopicClosed)
            }
            if (existingAssignment != null && existingAssignment[ChatTopicMessages.topicId] != topicId) {
                val currentTopic = ChatTopics.select(ChatTopics.isClosed)
                    .where {
                        (ChatTopics.id eq existingAssignment[ChatTopicMessages.topicId]) and
                            (ChatTopics.chatId eq chatId)
                    }
                    .firstOrNull()
                if (currentTopic?.get(ChatTopics.isClosed) == true) {
                    return@serverTransaction ChatTopicAssignResult.Failed(ChatTopicError.TopicClosed)
                }
            }
        }

        if (existingAssignment == null) {
            if (!hasTopicAssignmentCapacityInTx(chatId)) {
                return@serverTransaction ChatTopicAssignResult.Failed(ChatTopicError.AssignmentLimitReached)
            }
            ChatTopicMessages.insert {
                it[ChatTopicMessages.chatId] = chatId
                it[ChatTopicMessages.messageId] = messageId
                it[ChatTopicMessages.topicId] = topicId
                it[assignedBy] = actorId
                it[assignedAt] = now
            }
        } else {
            ChatTopicMessages.update({
                (ChatTopicMessages.chatId eq chatId) and (ChatTopicMessages.messageId eq messageId)
            }) {
                it[ChatTopicMessages.topicId] = topicId
                it[assignedBy] = actorId
                it[assignedAt] = now
            }
        }
        val nextUpdatedAt = maxOf(now, targetTopic[ChatTopics.updatedAt])
        ChatTopics.update({ (ChatTopics.id eq topicId) and (ChatTopics.chatId eq chatId) }) {
            it[updatedAt] = nextUpdatedAt
        }
        ChatTopicAssignResult.Updated(
            chatId = chatId,
            messageId = messageId,
            topicId = topicId,
            updatedAtMs = nextUpdatedAt,
            changed = true,
            recipientUserIds = participantIdsInTx(chatId),
        )
    }

    suspend fun updateTopicReadState(
        chatId: String,
        topicId: String,
        actorId: String,
        lastReadMessageId: String? = null,
        markedUnread: Boolean = false,
    ): ChatTopicReadStateResult {
        val cleanTopicId = topicId.trim()
        if (cleanTopicId.isEmpty()) return ChatTopicReadStateResult.Failed(ChatTopicError.NotFound)
        val cleanLastReadMessageId = lastReadMessageId?.trim()?.takeIf { it.isNotEmpty() }
        val now = clock()
        return try {
            updateTopicReadStateInTx(chatId, cleanTopicId, actorId, cleanLastReadMessageId, markedUnread, now)
        } catch (conflict: ExposedSQLException) {
            if (!isUniqueViolation(conflict)) throw conflict
            updateTopicReadStateInTx(chatId, cleanTopicId, actorId, cleanLastReadMessageId, markedUnread, now)
        }
    }

    private suspend fun updateTopicReadStateInTx(
        chatId: String,
        topicId: String,
        actorId: String,
        lastReadMessageId: String?,
        markedUnread: Boolean,
        now: Long,
    ): ChatTopicReadStateResult = serverTransaction {
        val access = resolveGroupAccessInTx(chatId, actorId, now, lockChat = true)
            ?: return@serverTransaction ChatTopicReadStateResult.Failed(ChatTopicError.ChatNotFound)
        if (access is GroupAccess.Error) {
            return@serverTransaction ChatTopicReadStateResult.Failed(access.error)
        }
        val topicExists = ChatTopics.select(ChatTopics.id)
            .where { (ChatTopics.id eq topicId) and (ChatTopics.chatId eq chatId) }
            .forUpdate()
            .firstOrNull() != null
        if (!topicExists) {
            return@serverTransaction ChatTopicReadStateResult.Failed(ChatTopicError.NotFound)
        }
        val assignedMessageIds = ChatTopicMessages.select(ChatTopicMessages.messageId)
            .where { (ChatTopicMessages.chatId eq chatId) and (ChatTopicMessages.topicId eq topicId) }
            .map { it[ChatTopicMessages.messageId] }
        val topicMessages = loadMessageMetadataByIdsInTx(chatId, assignedMessageIds).values.toList()
        val existing = ChatTopicReadStates.selectAll()
            .where {
                (ChatTopicReadStates.chatId eq chatId) and
                    (ChatTopicReadStates.topicId eq topicId) and
                    (ChatTopicReadStates.userId eq actorId)
            }
            .firstOrNull()
            ?.toStoredReadState()

        if (markedUnread) {
            val nextStored: StoredReadState
            val changed: Boolean
            if (existing == null) {
                val latest = latestMessageMeta(topicMessages)
                nextStored = StoredReadState(
                    lastReadMessageId = latest?.messageId,
                    lastReadTimestampMs = latest?.serverTimestampMs ?: 0L,
                    markedUnread = true,
                    updatedAtMs = now,
                )
                ChatTopicReadStates.insert {
                    it[ChatTopicReadStates.chatId] = chatId
                    it[ChatTopicReadStates.topicId] = topicId
                    it[ChatTopicReadStates.userId] = actorId
                    it[ChatTopicReadStates.lastReadMessageId] = nextStored.lastReadMessageId
                    it[ChatTopicReadStates.lastReadTimestamp] = nextStored.lastReadTimestampMs
                    it[ChatTopicReadStates.markedUnread] = true
                    it[ChatTopicReadStates.updatedAt] = nextStored.updatedAtMs
                }
                changed = true
            } else if (existing.markedUnread) {
                nextStored = existing
                changed = false
            } else {
                val nextUpdatedAt = maxOf(now, existing.updatedAtMs)
                nextStored = existing.copy(markedUnread = true, updatedAtMs = nextUpdatedAt)
                ChatTopicReadStates.update({
                    (ChatTopicReadStates.chatId eq chatId) and
                        (ChatTopicReadStates.topicId eq topicId) and
                        (ChatTopicReadStates.userId eq actorId)
                }) {
                    it[ChatTopicReadStates.markedUnread] = true
                    it[ChatTopicReadStates.updatedAt] = nextUpdatedAt
                }
                changed = true
            }
            return@serverTransaction ChatTopicReadStateResult.Updated(
                chatId = chatId,
                readState = buildTopicReadStateDto(topicId, actorId, nextStored, topicMessages),
                changed = changed,
            )
        }

        val targetMeta: MessageMeta? = if (lastReadMessageId != null) {
            val row = findChatMessageMetadataInTx(chatId, lastReadMessageId)
                ?: return@serverTransaction ChatTopicReadStateResult.Failed(ChatTopicError.MessageNotFound)
            MessageMeta(
                messageId = row[MessagingV2Messages.id],
                senderUserId = row[MessagingV2Messages.senderUserId],
                serverTimestampMs = row[MessagingV2Messages.serverTimestamp],
            )
        } else {
            latestMessageMeta(topicMessages)
        }
        val targetTimestamp = targetMeta?.serverTimestampMs ?: 0L
        val targetMessageId = targetMeta?.messageId
        val nextStored: StoredReadState
        val changed: Boolean
        if (existing == null) {
            if (targetMessageId != null || targetTimestamp > 0L) {
                nextStored = StoredReadState(
                    lastReadMessageId = targetMessageId,
                    lastReadTimestampMs = targetTimestamp,
                    markedUnread = false,
                    updatedAtMs = now,
                )
                ChatTopicReadStates.insert {
                    it[ChatTopicReadStates.chatId] = chatId
                    it[ChatTopicReadStates.topicId] = topicId
                    it[ChatTopicReadStates.userId] = actorId
                    it[ChatTopicReadStates.lastReadMessageId] = nextStored.lastReadMessageId
                    it[ChatTopicReadStates.lastReadTimestamp] = nextStored.lastReadTimestampMs
                    it[ChatTopicReadStates.markedUnread] = false
                    it[ChatTopicReadStates.updatedAt] = nextStored.updatedAtMs
                }
                changed = true
            } else {
                nextStored = StoredReadState(null, 0L, false, 0L)
                changed = false
            }
        } else {
            val cmp = compareWatermark(
                targetTimestamp,
                targetMessageId,
                existing.lastReadTimestampMs,
                existing.lastReadMessageId,
            )
            val advancesWatermark = cmp > 0
            val clearsMarkedUnread = existing.markedUnread && (lastReadMessageId == null || cmp >= 0)
            if (!advancesWatermark && !clearsMarkedUnread) {
                nextStored = existing
                changed = false
            } else {
                val nextTs = if (advancesWatermark) targetTimestamp else existing.lastReadTimestampMs
                val nextMsgId = if (advancesWatermark) targetMessageId else existing.lastReadMessageId
                val nextMarkedUnread = if (clearsMarkedUnread) false else existing.markedUnread
                val nextUpdatedAt = maxOf(now, existing.updatedAtMs)
                nextStored = StoredReadState(
                    lastReadMessageId = nextMsgId,
                    lastReadTimestampMs = nextTs,
                    markedUnread = nextMarkedUnread,
                    updatedAtMs = nextUpdatedAt,
                )
                ChatTopicReadStates.update({
                    (ChatTopicReadStates.chatId eq chatId) and
                        (ChatTopicReadStates.topicId eq topicId) and
                        (ChatTopicReadStates.userId eq actorId)
                }) {
                    it[ChatTopicReadStates.lastReadMessageId] = nextStored.lastReadMessageId
                    it[ChatTopicReadStates.lastReadTimestamp] = nextStored.lastReadTimestampMs
                    it[ChatTopicReadStates.markedUnread] = nextStored.markedUnread
                    it[ChatTopicReadStates.updatedAt] = nextStored.updatedAtMs
                }
                changed = true
            }
        }
        ChatTopicReadStateResult.Updated(
            chatId = chatId,
            readState = buildTopicReadStateDto(topicId, actorId, nextStored, topicMessages),
            changed = changed,
        )
    }

    suspend fun markAllTopicsRead(
        chatId: String,
        actorId: String,
    ): ChatTopicReadAllResult = serverTransaction {
        val now = clock()
        val access = resolveGroupAccessInTx(chatId, actorId, now, lockChat = true)
            ?: return@serverTransaction ChatTopicReadAllResult.Failed(ChatTopicError.ChatNotFound)
        if (access is GroupAccess.Error) {
            return@serverTransaction ChatTopicReadAllResult.Failed(access.error)
        }
        val topicIds = ChatTopics.select(ChatTopics.id)
            .where { ChatTopics.chatId eq chatId }
            .map { it[ChatTopics.id] }
        if (topicIds.isEmpty()) {
            return@serverTransaction ChatTopicReadAllResult.Updated(
                chatId = chatId,
                readStates = emptyList(),
                changedCount = 0,
            )
        }
        val assignmentRows = ChatTopicMessages.select(ChatTopicMessages.topicId, ChatTopicMessages.messageId)
            .where { ChatTopicMessages.chatId eq chatId }
            .toList()
        val messageMetaById = loadMessageMetadataByIdsInTx(
            chatId = chatId,
            messageIds = assignmentRows.map { it[ChatTopicMessages.messageId] },
        )
        val messagesByTopic = HashMap<String, MutableList<MessageMeta>>()
        for (row in assignmentRows) {
            val meta = messageMetaById[row[ChatTopicMessages.messageId]] ?: continue
            messagesByTopic.getOrPut(row[ChatTopicMessages.topicId]) { ArrayList() }.add(meta)
        }
        val existingByTopic = ChatTopicReadStates.selectAll()
            .where { (ChatTopicReadStates.chatId eq chatId) and (ChatTopicReadStates.userId eq actorId) }
            .associateBy { it[ChatTopicReadStates.topicId] }
        var changedCount = 0
        val readStates = topicIds.map { topicId ->
            val topicMessages = messagesByTopic[topicId].orEmpty()
            val latest = latestMessageMeta(topicMessages)
            val existing = existingByTopic[topicId]?.toStoredReadState()
            val targetTs = latest?.serverTimestampMs ?: 0L
            val targetId = latest?.messageId
            val finalStored: StoredReadState
            if (existing == null) {
                if (targetId != null || targetTs > 0L) {
                    finalStored = StoredReadState(
                        lastReadMessageId = targetId,
                        lastReadTimestampMs = targetTs,
                        markedUnread = false,
                        updatedAtMs = now,
                    )
                    ChatTopicReadStates.insert {
                        it[ChatTopicReadStates.chatId] = chatId
                        it[ChatTopicReadStates.topicId] = topicId
                        it[ChatTopicReadStates.userId] = actorId
                        it[ChatTopicReadStates.lastReadMessageId] = finalStored.lastReadMessageId
                        it[ChatTopicReadStates.lastReadTimestamp] = finalStored.lastReadTimestampMs
                        it[ChatTopicReadStates.markedUnread] = false
                        it[ChatTopicReadStates.updatedAt] = finalStored.updatedAtMs
                    }
                    changedCount++
                } else {
                    finalStored = StoredReadState(null, 0L, false, 0L)
                }
            } else {
                val cmp = compareWatermark(targetTs, targetId, existing.lastReadTimestampMs, existing.lastReadMessageId)
                val advances = cmp > 0
                val clears = existing.markedUnread
                if (advances || clears) {
                    val nextUpdatedAt = maxOf(now, existing.updatedAtMs)
                    finalStored = StoredReadState(
                        lastReadMessageId = if (advances) targetId else existing.lastReadMessageId,
                        lastReadTimestampMs = if (advances) targetTs else existing.lastReadTimestampMs,
                        markedUnread = false,
                        updatedAtMs = nextUpdatedAt,
                    )
                    ChatTopicReadStates.update({
                        (ChatTopicReadStates.chatId eq chatId) and
                            (ChatTopicReadStates.topicId eq topicId) and
                            (ChatTopicReadStates.userId eq actorId)
                    }) {
                        it[ChatTopicReadStates.lastReadMessageId] = finalStored.lastReadMessageId
                        it[ChatTopicReadStates.lastReadTimestamp] = finalStored.lastReadTimestampMs
                        it[ChatTopicReadStates.markedUnread] = false
                        it[ChatTopicReadStates.updatedAt] = finalStored.updatedAtMs
                    }
                    changedCount++
                } else {
                    finalStored = existing
                }
            }
            buildTopicReadStateDto(topicId, actorId, finalStored, topicMessages)
        }
        ChatTopicReadAllResult.Updated(
            chatId = chatId,
            readStates = readStates,
            changedCount = changedCount,
        )
    }

    /** Only reads immutable transport metadata (never envelopes or ciphertext). */
    private fun findChatMessageMetadataInTx(chatId: String, messageId: String): ResultRow? =
        MessagingV2Messages.select(
            MessagingV2Messages.id,
            MessagingV2Messages.conversationId,
            MessagingV2Messages.senderUserId,
            MessagingV2Messages.recordClass,
            MessagingV2Messages.serverTimestamp,
        )
            .where {
                (MessagingV2Messages.id eq messageId) and
                    (MessagingV2Messages.conversationId eq chatId) and
                    (MessagingV2Messages.recordClass eq MessagingV2RecordClass.MESSAGE)
            }
            .limit(1)
            .firstOrNull()

    /** Only reads immutable transport metadata in bounded chunks (never envelopes or ciphertext). */
    private fun loadMessageMetadataByIdsInTx(
        chatId: String,
        messageIds: List<String>,
    ): Map<String, MessageMeta> {
        val uniqueIds = messageIds.distinct()
        if (uniqueIds.isEmpty()) return emptyMap()
        val result = HashMap<String, MessageMeta>(uniqueIds.size)
        uniqueIds.chunked(MESSAGE_META_QUERY_CHUNK).forEach { chunk ->
            MessagingV2Messages.select(
                MessagingV2Messages.id,
                MessagingV2Messages.senderUserId,
                MessagingV2Messages.serverTimestamp,
            )
                .where {
                    (MessagingV2Messages.conversationId eq chatId) and
                        (MessagingV2Messages.recordClass eq MessagingV2RecordClass.MESSAGE) and
                        (MessagingV2Messages.id inList chunk)
                }
                .forEach { row ->
                    val id = row[MessagingV2Messages.id]
                    result[id] = MessageMeta(
                        messageId = id,
                        senderUserId = row[MessagingV2Messages.senderUserId],
                        serverTimestampMs = row[MessagingV2Messages.serverTimestamp],
                    )
                }
        }
        return result
    }

    /**
     * 在 V2 发送事务内单调推进发送者本人在目标话题上的已读水位，避免其他设备误计未读。
     * 不读取正文或信封。
     */
    internal fun advanceReadStateForOwnMessageInTx(
        chatId: String,
        topicId: String,
        senderUserId: String,
        messageId: String,
        serverTimestampMs: Long,
    ) {
        val existing = ChatTopicReadStates.selectAll()
            .where {
                (ChatTopicReadStates.chatId eq chatId) and
                    (ChatTopicReadStates.topicId eq topicId) and
                    (ChatTopicReadStates.userId eq senderUserId)
            }
            .firstOrNull()
            ?.toStoredReadState()
        if (existing == null) {
            ChatTopicReadStates.insert {
                it[ChatTopicReadStates.chatId] = chatId
                it[ChatTopicReadStates.topicId] = topicId
                it[ChatTopicReadStates.userId] = senderUserId
                it[ChatTopicReadStates.lastReadMessageId] = messageId
                it[ChatTopicReadStates.lastReadTimestamp] = serverTimestampMs
                it[ChatTopicReadStates.markedUnread] = false
                it[ChatTopicReadStates.updatedAt] = serverTimestampMs
            }
            return
        }
        val cmp = compareWatermark(
            serverTimestampMs,
            messageId,
            existing.lastReadTimestampMs,
            existing.lastReadMessageId,
        )
        if (cmp > 0 || existing.markedUnread) {
            ChatTopicReadStates.update({
                (ChatTopicReadStates.chatId eq chatId) and
                    (ChatTopicReadStates.topicId eq topicId) and
                    (ChatTopicReadStates.userId eq senderUserId)
            }) {
                if (cmp > 0) {
                    it[ChatTopicReadStates.lastReadMessageId] = messageId
                    it[ChatTopicReadStates.lastReadTimestamp] = serverTimestampMs
                }
                it[ChatTopicReadStates.markedUnread] = false
                it[ChatTopicReadStates.updatedAt] = maxOf(serverTimestampMs, existing.updatedAtMs)
            }
        }
    }

    /**
     * V2 发送事务内的只读归属查询；调用方必须已在当前线程开启事务。
     * 不读取正文或信封，只返回公开组织元数据。
     */
    internal fun findAssignedTopicIdInTx(chatId: String, messageId: String): String? =
        ChatTopicMessages.select(ChatTopicMessages.topicId)
            .where {
                (ChatTopicMessages.chatId eq chatId) and
                    (ChatTopicMessages.messageId eq messageId)
            }
            .limit(1)
            .firstOrNull()
            ?.get(ChatTopicMessages.topicId)

    /**
     * 在调用方事务内锁定目标话题，供消息准入与话题发送共用同一锁序。
     */
    internal fun lockTopicForSendInTx(chatId: String, topicId: String): LockedTopicForSend? =
        ChatTopics.select(ChatTopics.id, ChatTopics.isClosed, ChatTopics.updatedAt)
            .where { (ChatTopics.id eq topicId) and (ChatTopics.chatId eq chatId) }
            .forUpdate()
            .firstOrNull()
            ?.let { row ->
                LockedTopicForSend(
                    id = row[ChatTopics.id],
                    isClosed = row[ChatTopics.isClosed],
                    updatedAt = row[ChatTopics.updatedAt],
                )
            }

    /** 在当前事务内判断群话题归属是否仍有容量。 */
    internal fun hasTopicAssignmentCapacityInTx(chatId: String): Boolean =
        ChatTopicMessages.select(ChatTopicMessages.messageId)
            .where { ChatTopicMessages.chatId eq chatId }
            .count() < MAX_ASSIGNMENTS_PER_CHAT

    /**
     * 在调用方事务内为刚写入的消息建立话题归属并刷新话题排序时间。
     * 返回写入后的 updatedAt。
     */
    internal fun assignNewMessageToTopicInTx(
        chatId: String,
        topicId: String,
        messageId: String,
        assignedBy: String,
        assignedAt: Long,
        previousTopicUpdatedAt: Long,
    ): Long {
        ChatTopicMessages.insert {
            it[ChatTopicMessages.chatId] = chatId
            it[ChatTopicMessages.messageId] = messageId
            it[ChatTopicMessages.topicId] = topicId
            it[ChatTopicMessages.assignedBy] = assignedBy
            it[ChatTopicMessages.assignedAt] = assignedAt
        }
        val nextUpdatedAt = maxOf(assignedAt, previousTopicUpdatedAt)
        ChatTopics.update({ (ChatTopics.id eq topicId) and (ChatTopics.chatId eq chatId) }) {
            it[updatedAt] = nextUpdatedAt
        }
        return nextUpdatedAt
    }

    internal data class LockedTopicForSend(
        val id: String,
        val isClosed: Boolean,
        val updatedAt: Long,
    )

    private fun resolveGroupAccessInTx(
        chatId: String,
        actorId: String,
        now: Long,
        lockChat: Boolean,
    ): GroupAccess? {
        val baseQuery = Chats.select(Chats.id, Chats.isGroup, Chats.chatType)
            .where { Chats.id eq chatId }
        val chat = (if (lockChat) baseQuery.forUpdate() else baseQuery.limit(1))
            .firstOrNull()
            ?: return null
        if (!chat[Chats.isGroup] || chat[Chats.chatType] != ChatType.GROUP) {
            return GroupAccess.Error(ChatTopicError.NotGroup)
        }
        val participant = ChatParticipants.select(ChatParticipants.role, ChatParticipants.mutedUntil)
            .where {
                (ChatParticipants.chatId eq chatId) and (ChatParticipants.userId eq actorId)
            }
            .limit(1)
            .firstOrNull()
            ?: return GroupAccess.Error(ChatTopicError.Forbidden)
        val role = participant[ChatParticipants.role]
        val isManager = role in ADMIN_ROLES
        val isMuted = role != ROLE_OWNER && participant[ChatParticipants.mutedUntil] > now
        return GroupAccess.Member(isManager = isManager, isMuted = isMuted)
    }

    private fun participantIdsInTx(chatId: String): List<String> =
        ChatParticipants.select(ChatParticipants.userId)
            .where { ChatParticipants.chatId eq chatId }
            .map { it[ChatParticipants.userId] }
            .distinct()

    private fun toTopicDto(row: ResultRow): ChatTopicDto = ChatTopicDto(
        id = row[ChatTopics.id],
        chatId = row[ChatTopics.chatId],
        title = row[ChatTopics.title],
        iconEmoji = row[ChatTopics.iconEmoji],
        isPinned = row[ChatTopics.isPinned],
        isClosed = row[ChatTopics.isClosed],
        createdBy = row[ChatTopics.createdBy],
        createdAtMs = row[ChatTopics.createdAt],
        updatedAtMs = row[ChatTopics.updatedAt],
    )

    private fun ResultRow.toStoredReadState(): StoredReadState = StoredReadState(
        lastReadMessageId = this[ChatTopicReadStates.lastReadMessageId],
        lastReadTimestampMs = this[ChatTopicReadStates.lastReadTimestamp],
        markedUnread = this[ChatTopicReadStates.markedUnread],
        updatedAtMs = this[ChatTopicReadStates.updatedAt],
    )

    private fun buildTopicReadStateDto(
        topicId: String,
        actorId: String,
        stored: StoredReadState?,
        topicMessages: List<MessageMeta>,
    ): ChatTopicReadStateDto {
        val lastReadMessageId = stored?.lastReadMessageId
        val lastReadTimestampMs = stored?.lastReadTimestampMs ?: 0L
        val unreadIncoming = topicMessages
            .filter { meta ->
                meta.senderUserId != actorId &&
                    isMessageAfterWatermark(
                        timestampMs = meta.serverTimestampMs,
                        messageId = meta.messageId,
                        lastReadTimestampMs = lastReadTimestampMs,
                        lastReadMessageId = lastReadMessageId,
                    )
            }
            .sortedWith(compareBy<MessageMeta> { it.serverTimestampMs }.thenBy { it.messageId })
        return ChatTopicReadStateDto(
            topicId = topicId,
            lastReadMessageId = lastReadMessageId,
            lastReadTimestampMs = lastReadTimestampMs,
            markedUnread = stored?.markedUnread == true,
            unreadCount = unreadIncoming.size,
            firstUnreadMessageId = unreadIncoming.firstOrNull()?.messageId,
            updatedAtMs = stored?.updatedAtMs ?: 0L,
        )
    }

    private fun latestMessageMeta(messages: List<MessageMeta>): MessageMeta? =
        messages.maxWithOrNull(compareBy<MessageMeta> { it.serverTimestampMs }.thenBy { it.messageId })

    private data class MessageMeta(
        val messageId: String,
        val senderUserId: String,
        val serverTimestampMs: Long,
    )

    private data class StoredReadState(
        val lastReadMessageId: String?,
        val lastReadTimestampMs: Long,
        val markedUnread: Boolean,
        val updatedAtMs: Long,
    )

    private sealed interface GroupAccess {
        data class Member(val isManager: Boolean, val isMuted: Boolean) : GroupAccess
        data class Error(val error: ChatTopicError) : GroupAccess
    }

    companion object {
        const val DEFAULT_ICON_EMOJI = "💬"
        const val MAX_TITLE_LENGTH = 32
        const val MAX_ICON_LENGTH = 16
        const val MAX_TOPICS_PER_CHAT = 50
        const val MAX_ASSIGNMENTS_PER_CHAT = 2000
        private const val MESSAGE_META_QUERY_CHUNK = 500
        private const val ROLE_OWNER = "OWNER"
        private const val ROLE_ADMIN = "ADMIN"
        private val ADMIN_ROLES = setOf(ROLE_OWNER, ROLE_ADMIN)
        private val WHITESPACE_REGEX = Regex("\\s+")

        fun normalizeTitle(raw: String): String =
            raw.replace(WHITESPACE_REGEX, " ").trim()

        fun normalizeTitleKey(cleanTitle: String): String =
            cleanTitle.lowercase(Locale.ROOT)

        fun normalizeIcon(raw: String): String =
            raw.trim().take(MAX_ICON_LENGTH).ifEmpty { DEFAULT_ICON_EMOJI }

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
    }
}
