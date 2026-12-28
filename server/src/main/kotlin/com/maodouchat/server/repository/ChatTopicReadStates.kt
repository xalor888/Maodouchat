package com.maodouchat.server.repository

import com.maodouchat.server.db.ChatTopicMessages
import com.maodouchat.server.db.ChatTopicReadStates
import com.maodouchat.server.db.ChatTopics
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.service.isUniqueViolation
import org.jetbrains.exposed.exceptions.ExposedSQLException
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update

internal suspend fun ChatTopicRepository.updateTopicReadStateImpl(
    chatId: String,
    topicId: String,
    actorId: String,
    lastReadMessageId: String?,
    markedUnread: Boolean,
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

private suspend fun ChatTopicRepository.updateTopicReadStateInTx(
    chatId: String,
    topicId: String,
    actorId: String,
    lastReadMessageId: String?,
    markedUnread: Boolean,
    now: Long,
): ChatTopicReadStateResult = serverTransaction {
    val access = resolveTopicGroupAccessInTx(chatId, actorId, now, lockChat = true)
        ?: return@serverTransaction ChatTopicReadStateResult.Failed(ChatTopicError.ChatNotFound)
    if (access is TopicGroupAccess.Error) {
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
        ?.toStoredTopicReadState()

    if (markedUnread) {
        val nextStored: StoredTopicReadState
        val changed: Boolean
        if (existing == null) {
            val latest = latestTopicMessageMeta(topicMessages)
            nextStored = StoredTopicReadState(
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

    val targetMeta: TopicMessageMeta? = if (lastReadMessageId != null) {
        val row = findChatMessageMetadataInTx(chatId, lastReadMessageId)
            ?: return@serverTransaction ChatTopicReadStateResult.Failed(ChatTopicError.MessageNotFound)
        TopicMessageMeta(
            messageId = row[MessagingV2Messages.id],
            senderUserId = row[MessagingV2Messages.senderUserId],
            serverTimestampMs = row[MessagingV2Messages.serverTimestamp],
        )
    } else {
        latestTopicMessageMeta(topicMessages)
    }
    val targetTimestamp = targetMeta?.serverTimestampMs ?: 0L
    val targetMessageId = targetMeta?.messageId
    val nextStored: StoredTopicReadState
    val changed: Boolean
    if (existing == null) {
        if (targetMessageId != null || targetTimestamp > 0L) {
            nextStored = StoredTopicReadState(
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
            nextStored = StoredTopicReadState(null, 0L, false, 0L)
            changed = false
        }
    } else {
        val cmp = ChatTopicRepository.compareWatermark(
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
            nextStored = StoredTopicReadState(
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

internal suspend fun ChatTopicRepository.markAllTopicsReadImpl(
    chatId: String,
    actorId: String,
): ChatTopicReadAllResult = serverTransaction {
    val now = clock()
    val access = resolveTopicGroupAccessInTx(chatId, actorId, now, lockChat = true)
        ?: return@serverTransaction ChatTopicReadAllResult.Failed(ChatTopicError.ChatNotFound)
    if (access is TopicGroupAccess.Error) {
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
    val messagesByTopic = HashMap<String, MutableList<TopicMessageMeta>>()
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
        val latest = latestTopicMessageMeta(topicMessages)
        val existing = existingByTopic[topicId]?.toStoredTopicReadState()
        val targetTs = latest?.serverTimestampMs ?: 0L
        val targetId = latest?.messageId
        val finalStored: StoredTopicReadState
        if (existing == null) {
            if (targetId != null || targetTs > 0L) {
                finalStored = StoredTopicReadState(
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
                finalStored = StoredTopicReadState(null, 0L, false, 0L)
            }
        } else {
            val cmp = ChatTopicRepository.compareWatermark(
                targetTs,
                targetId,
                existing.lastReadTimestampMs,
                existing.lastReadMessageId,
            )
            val advances = cmp > 0
            val clears = existing.markedUnread
            if (advances || clears) {
                val nextUpdatedAt = maxOf(now, existing.updatedAtMs)
                finalStored = StoredTopicReadState(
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

internal fun advanceReadStateForOwnMessageInTxImpl(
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
        ?.toStoredTopicReadState()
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
    val cmp = ChatTopicRepository.compareWatermark(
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
