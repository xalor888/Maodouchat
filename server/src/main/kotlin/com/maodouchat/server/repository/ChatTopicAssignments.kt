package com.maodouchat.server.repository

import com.maodouchat.server.db.ChatTopicMessages
import com.maodouchat.server.db.ChatTopics
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.service.isUniqueViolation
import org.jetbrains.exposed.exceptions.ExposedSQLException
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update

internal suspend fun ChatTopicRepository.assignMessageImpl(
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

private suspend fun ChatTopicRepository.assignMessageInTx(
    chatId: String,
    messageId: String,
    topicId: String?,
    actorId: String,
    now: Long,
): ChatTopicAssignResult = serverTransaction {
    val access = resolveTopicGroupAccessInTx(chatId, actorId, now, lockChat = true)
        ?: return@serverTransaction ChatTopicAssignResult.Failed(ChatTopicError.ChatNotFound)
    if (access is TopicGroupAccess.Error) {
        return@serverTransaction ChatTopicAssignResult.Failed(access.error)
    }
    val member = access as TopicGroupAccess.Member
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
            recipientUserIds = if (removed > 0) topicParticipantIdsInTx(chatId) else emptyList(),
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
        recipientUserIds = topicParticipantIdsInTx(chatId),
    )
}

internal fun findAssignedTopicIdInTxImpl(chatId: String, messageId: String): String? =
    ChatTopicMessages.select(ChatTopicMessages.topicId)
        .where {
            (ChatTopicMessages.chatId eq chatId) and
                (ChatTopicMessages.messageId eq messageId)
        }
        .limit(1)
        .firstOrNull()
        ?.get(ChatTopicMessages.topicId)

internal fun lockTopicForSendInTxImpl(
    chatId: String,
    topicId: String,
): ChatTopicRepository.LockedTopicForSend? =
    ChatTopics.select(ChatTopics.id, ChatTopics.isClosed, ChatTopics.updatedAt)
        .where { (ChatTopics.id eq topicId) and (ChatTopics.chatId eq chatId) }
        .forUpdate()
        .firstOrNull()
        ?.let { row ->
            ChatTopicRepository.LockedTopicForSend(
                id = row[ChatTopics.id],
                isClosed = row[ChatTopics.isClosed],
                updatedAt = row[ChatTopics.updatedAt],
            )
        }

internal fun hasTopicAssignmentCapacityInTxImpl(chatId: String): Boolean =
    ChatTopicMessages.select(ChatTopicMessages.messageId)
        .where { ChatTopicMessages.chatId eq chatId }
        .count() < ChatTopicRepository.MAX_ASSIGNMENTS_PER_CHAT

internal fun assignNewMessageToTopicInTxImpl(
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
