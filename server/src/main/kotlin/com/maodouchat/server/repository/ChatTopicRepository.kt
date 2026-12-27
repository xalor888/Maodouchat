package com.maodouchat.server.repository

import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.ChatTopicMessages
import com.maodouchat.server.db.ChatTopics
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.messaging.v2.MessagingV2RecordClass
import com.maodouchat.server.model.ChatTopicAssignmentDto
import com.maodouchat.server.model.ChatTopicDto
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
        val assignments = ChatTopicMessages.selectAll()
            .where { ChatTopicMessages.chatId eq chatId }
            .orderBy(
                ChatTopicMessages.assignedAt to SortOrder.ASC,
                ChatTopicMessages.messageId to SortOrder.ASC,
            )
            .mapNotNull { row ->
                val assignedTopicId = row[ChatTopicMessages.topicId]
                if (assignedTopicId !in validTopicIds) {
                    null
                } else {
                    ChatTopicAssignmentDto(
                        messageId = row[ChatTopicMessages.messageId],
                        topicId = assignedTopicId,
                        assignedBy = row[ChatTopicMessages.assignedBy],
                        assignedAtMs = row[ChatTopicMessages.assignedAt],
                    )
                }
            }
        ChatTopicListResult.Loaded(
            ChatTopicsSnapshotResponse(
                chatId = chatId,
                topics = topics,
                assignments = assignments,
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

    /** Only reads immutable transport metadata (never envelopes or ciphertext). */
    private fun findChatMessageMetadataInTx(chatId: String, messageId: String): ResultRow? =
        MessagingV2Messages.select(
            MessagingV2Messages.id,
            MessagingV2Messages.conversationId,
            MessagingV2Messages.senderUserId,
            MessagingV2Messages.recordClass,
        )
            .where {
                (MessagingV2Messages.id eq messageId) and
                    (MessagingV2Messages.conversationId eq chatId) and
                    (MessagingV2Messages.recordClass eq MessagingV2RecordClass.MESSAGE)
            }
            .limit(1)
            .firstOrNull()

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
    }
}
