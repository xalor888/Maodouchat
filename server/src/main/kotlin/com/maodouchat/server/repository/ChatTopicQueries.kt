package com.maodouchat.server.repository

import com.maodouchat.server.db.ChatTopicMessages
import com.maodouchat.server.db.ChatTopicReadStates
import com.maodouchat.server.db.ChatTopics
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.model.ChatTopicAssignmentDto
import com.maodouchat.server.model.ChatTopicDto
import com.maodouchat.server.model.ChatTopicsSnapshotResponse
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.selectAll
import java.util.Locale

internal suspend fun ChatTopicRepository.listTopicsImpl(
    chatId: String,
    actorId: String,
): ChatTopicListResult = serverTransaction {
    val now = clock()
    val access = resolveTopicGroupAccessInTx(chatId, actorId, now, lockChat = false)
        ?: return@serverTransaction ChatTopicListResult.Failed(ChatTopicError.ChatNotFound)
    if (access is TopicGroupAccess.Error) {
        return@serverTransaction ChatTopicListResult.Failed(access.error)
    }
    val member = access as TopicGroupAccess.Member
    val topics = ChatTopics.selectAll()
        .where { ChatTopics.chatId eq chatId }
        .orderBy(
            ChatTopics.isPinned to SortOrder.DESC,
            ChatTopics.updatedAt to SortOrder.DESC,
            ChatTopics.id to SortOrder.ASC,
        )
        .map { it.toTopicDto() }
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
    val messagesByTopic = HashMap<String, MutableList<TopicMessageMeta>>()
    for (row in assignmentRows) {
        val topicId = row[ChatTopicMessages.topicId]
        val meta = messageMetaById[row[ChatTopicMessages.messageId]] ?: continue
        messagesByTopic.getOrPut(topicId) { ArrayList() }.add(meta)
    }
    val storedReadStatesByTopic = ChatTopicReadStates.selectAll()
        .where { (ChatTopicReadStates.chatId eq chatId) and (ChatTopicReadStates.userId eq actorId) }
        .associateBy { it[ChatTopicReadStates.topicId] }
    val readStates = topics.map { topic ->
        val stored = storedReadStatesByTopic[topic.id]?.toStoredTopicReadState()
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
