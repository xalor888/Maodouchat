package com.maodouchat.server.repository

import com.maodouchat.server.db.ChatTopicMessages
import com.maodouchat.server.db.ChatTopicReadStates
import com.maodouchat.server.db.ChatTopics
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.model.ChatTopicDto
import com.maodouchat.server.service.isUniqueViolation
import org.jetbrains.exposed.exceptions.ExposedSQLException
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update

internal suspend fun ChatTopicRepository.createTopicImpl(
    chatId: String,
    actorId: String,
    title: String,
    iconEmoji: String,
): ChatTopicMutateResult {
    val cleanTitle = ChatTopicRepository.normalizeTitle(title)
    if (cleanTitle.isEmpty()) return ChatTopicMutateResult.Failed(ChatTopicError.BlankTitle)
    if (cleanTitle.length > ChatTopicRepository.MAX_TITLE_LENGTH) {
        return ChatTopicMutateResult.Failed(ChatTopicError.TitleTooLong)
    }
    val normalizedTitle = ChatTopicRepository.normalizeTitleKey(cleanTitle)
    val cleanIcon = ChatTopicRepository.normalizeIcon(iconEmoji)
    val now = clock()
    return try {
        serverTransaction {
            val access = resolveTopicGroupAccessInTx(chatId, actorId, now, lockChat = true)
                ?: return@serverTransaction ChatTopicMutateResult.Failed(ChatTopicError.ChatNotFound)
            if (access is TopicGroupAccess.Error) {
                return@serverTransaction ChatTopicMutateResult.Failed(access.error)
            }
            val member = access as TopicGroupAccess.Member
            if (!member.isManager) {
                return@serverTransaction ChatTopicMutateResult.Failed(ChatTopicError.Forbidden)
            }
            val existingCount = ChatTopics.select(ChatTopics.id)
                .where { ChatTopics.chatId eq chatId }
                .count()
            if (existingCount >= ChatTopicRepository.MAX_TOPICS_PER_CHAT) {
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
                recipientUserIds = topicParticipantIdsInTx(chatId),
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

internal suspend fun ChatTopicRepository.updateTopicImpl(
    chatId: String,
    topicId: String,
    actorId: String,
    title: String?,
    iconEmoji: String?,
    isPinned: Boolean?,
    isClosed: Boolean?,
): ChatTopicMutateResult {
    val cleanTitle = title?.let(ChatTopicRepository::normalizeTitle)
    if (cleanTitle != null) {
        if (cleanTitle.isEmpty()) return ChatTopicMutateResult.Failed(ChatTopicError.BlankTitle)
        if (cleanTitle.length > ChatTopicRepository.MAX_TITLE_LENGTH) {
            return ChatTopicMutateResult.Failed(ChatTopicError.TitleTooLong)
        }
    }
    val cleanIcon = iconEmoji?.let(ChatTopicRepository::normalizeIcon)
    val now = clock()
    return try {
        serverTransaction {
            val access = resolveTopicGroupAccessInTx(chatId, actorId, now, lockChat = true)
                ?: return@serverTransaction ChatTopicMutateResult.Failed(ChatTopicError.ChatNotFound)
            if (access is TopicGroupAccess.Error) {
                return@serverTransaction ChatTopicMutateResult.Failed(access.error)
            }
            val member = access as TopicGroupAccess.Member
            if (!member.isManager) {
                return@serverTransaction ChatTopicMutateResult.Failed(ChatTopicError.Forbidden)
            }
            val existing = ChatTopics.selectAll()
                .where { (ChatTopics.id eq topicId) and (ChatTopics.chatId eq chatId) }
                .forUpdate()
                .firstOrNull()
                ?: return@serverTransaction ChatTopicMutateResult.Failed(ChatTopicError.NotFound)
            val nextTitle = cleanTitle ?: existing[ChatTopics.title]
            val nextTitleKey = ChatTopicRepository.normalizeTitleKey(nextTitle)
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
                recipientUserIds = topicParticipantIdsInTx(chatId),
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

internal suspend fun ChatTopicRepository.deleteTopicImpl(
    chatId: String,
    topicId: String,
    actorId: String,
): ChatTopicDeleteResult = serverTransaction {
    val now = clock()
    val access = resolveTopicGroupAccessInTx(chatId, actorId, now, lockChat = true)
        ?: return@serverTransaction ChatTopicDeleteResult.Failed(ChatTopicError.ChatNotFound)
    if (access is TopicGroupAccess.Error) {
        return@serverTransaction ChatTopicDeleteResult.Failed(access.error)
    }
    val member = access as TopicGroupAccess.Member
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
        recipientUserIds = topicParticipantIdsInTx(chatId),
    )
}
