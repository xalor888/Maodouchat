package com.maodouchat.server.repository

import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.serverTransaction
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update

/** 群成员面向资料：头衔与个人群昵称。 */

suspend fun GroupProfileRepository.updateMemberTitle(
    chatId: String,
    actorId: String,
    targetUserId: String,
    title: String?,
): GroupMemberMutationResult = serverTransaction {
    val access = GroupMutationTransaction.lockForAdmin(chatId, actorId)
    if (access is Denied) return@serverTransaction access.result
    val participants = ChatParticipants.selectAll()
        .where { ChatParticipants.chatId eq chatId }
        .toList()
    val actorRole = participants.first { it[ChatParticipants.userId] == actorId }[ChatParticipants.role]
    val targetRole = participants.firstOrNull { it[ChatParticipants.userId] == targetUserId }
        ?.get(ChatParticipants.role)
        ?: return@serverTransaction GroupMemberMutationResult.TARGET_NOT_PARTICIPANT
    when {
        actorId == targetUserId -> return@serverTransaction GroupMemberMutationResult.SELF_NOT_ALLOWED
        targetRole == GroupMutationTransaction.ROLE_OWNER &&
            actorRole != GroupMutationTransaction.ROLE_OWNER ->
            return@serverTransaction GroupMemberMutationResult.OWNER_PROTECTED
        actorRole == GroupMutationTransaction.ROLE_ADMIN &&
            targetRole == GroupMutationTransaction.ROLE_ADMIN ->
            return@serverTransaction GroupMemberMutationResult.PEER_ADMIN_PROTECTED
    }
    val updated = ChatParticipants.update({
        (ChatParticipants.chatId eq chatId) and
            (ChatParticipants.userId eq targetUserId)
    }) {
        it[ChatParticipants.title] = title
    }
    if (updated != 1) return@serverTransaction GroupMemberMutationResult.TARGET_NOT_PARTICIPANT
    GroupMutationTransaction.bumpRevision(chatId, (access as Allowed).chat[Chats.memberRevision])
    GroupMutationTransaction.insertAudit(chatId, actorId, "TITLE_UPDATED", targetUserId)
    recordConversationSyncEventInTx(
        isGroup = true,
        conversationId = chatId,
        payloadRef = UserEventPayloadRef.METADATA_CHANGED,
    )
    GroupMemberMutationResult.UPDATED
}

suspend fun GroupProfileRepository.updateOwnNickname(
    chatId: String,
    userId: String,
    nickname: String?,
): GroupMemberMutationResult = serverTransaction {
    val chat = Chats.selectAll().where { Chats.id eq chatId }.forUpdate().firstOrNull()
        ?: return@serverTransaction GroupMemberMutationResult.CHAT_NOT_FOUND
    if (!chat[Chats.isGroup]) return@serverTransaction GroupMemberMutationResult.NOT_GROUP
    val updated = ChatParticipants.update({
        (ChatParticipants.chatId eq chatId) and
            (ChatParticipants.userId eq userId)
    }) {
        it[ChatParticipants.groupNickname] = nickname
    }
    if (updated != 1) return@serverTransaction GroupMemberMutationResult.ACTOR_NOT_PARTICIPANT
    GroupMutationTransaction.bumpRevision(chatId, chat[Chats.memberRevision])
    GroupMutationTransaction.insertAudit(chatId, userId, "NICKNAME_UPDATED", userId)
    recordConversationSyncEventInTx(
        isGroup = true,
        conversationId = chatId,
        payloadRef = UserEventPayloadRef.METADATA_CHANGED,
    )
    GroupMemberMutationResult.UPDATED
}
