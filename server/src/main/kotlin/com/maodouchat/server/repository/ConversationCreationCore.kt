package com.maodouchat.server.repository

import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.model.ChatType
import java.util.UUID
import org.jetbrains.exposed.sql.batchInsert
import org.jetbrains.exposed.sql.insert

/** 会话创建核心簇：群/单聊创建入口。 */

suspend fun ConversationCreationRepository.create(
    participantIds: List<String>,
    isGroup: Boolean = false,
    groupName: String? = null,
    creatorId: String? = null,
    chatType: String = if (isGroup) ChatType.GROUP else ChatType.DIRECT,
): CreatedConversation = serverTransaction {
    createInTx(
        participantIds = participantIds,
        isGroup = isGroup,
        groupName = groupName,
        creatorId = creatorId,
        chatType = chatType,
    )
}

internal fun ConversationCreationRepository.createInTx(
    participantIds: List<String>,
    isGroup: Boolean = false,
    groupName: String? = null,
    creatorId: String? = null,
    chatType: String = if (isGroup) ChatType.GROUP else ChatType.DIRECT,
): CreatedConversation {
    val uniqueParticipantIds = participantIds.distinct()
    if (uniqueParticipantIds.isEmpty()) reject(ConversationCreationFailure.PARTICIPANTS_EMPTY)
    if (creatorId != null && creatorId !in uniqueParticipantIds) {
        reject(ConversationCreationFailure.CREATOR_NOT_PARTICIPANT, creatorId)
    }
    validateParticipantsInTx(uniqueParticipantIds).throwIfInvalid()
    val chatId = "c_${UUID.randomUUID()}"
    Chats.insert {
        it[id] = chatId
        it[Chats.isGroup] = isGroup
        it[Chats.chatType] = chatType
        it[Chats.groupName] = groupName
        it[memberRevision] = if (isGroup) 1 else 0
    }
    val now = System.currentTimeMillis()
    ChatParticipants.batchInsert(uniqueParticipantIds) { userId ->
        this[ChatParticipants.chatId] = chatId
        this[ChatParticipants.userId] = userId
        this[ChatParticipants.joinedAt] = now
        this[ChatParticipants.role] = if (
            isGroup && userId == (creatorId ?: uniqueParticipantIds.first())
        ) ROLE_OWNER else ROLE_MEMBER
    }
    // Phase 4：新会话必须进统一事件流——群/频道写 1 条哨兵事件（O(1) 扇出），
    // 私聊按参与者各写 1 条，否则离线成员在同步里学不到这个新会话。
    recordConversationSyncEventInTx(
        isGroup = isGroup,
        conversationId = chatId,
        payloadRef = UserEventPayloadRef.CREATED,
        targetUserIds = uniqueParticipantIds,
        nowMs = now,
    )
    return CreatedConversation(chatId)
}

internal const val ROLE_MEMBER = "MEMBER"
