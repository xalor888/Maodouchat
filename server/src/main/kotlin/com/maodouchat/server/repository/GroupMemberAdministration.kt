package com.maodouchat.server.repository

// 群成员管理簇：移出、改角色、转让群主（原 GroupMembershipChanges 扩展按域拆出，零行为改动）。

import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.ChatUserSettings
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.BotApps
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.serverTransaction
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq

suspend fun GroupMembershipRepository.removeMember(
    chatId: String,
    actorId: String,
    targetUserId: String,
    requireBotDeliverable: Boolean = false,
): com.maodouchat.server.repository.GroupMemberMutationResult = serverTransaction {
    removeMemberInTx(chatId, actorId, targetUserId, requireBotDeliverable)
}

internal fun GroupMembershipRepository.removeMemberInTx(
    chatId: String,
    actorId: String,
    targetUserId: String,
    requireBotDeliverable: Boolean = false,
): com.maodouchat.server.repository.GroupMemberMutationResult {
    if (requireBotDeliverable && !BotRepository.isBotDeliverableInTx(actorId, System.currentTimeMillis())) {
        return com.maodouchat.server.repository.GroupMemberMutationResult.FORBIDDEN
    }
    val chat = Chats.selectAll().where { Chats.id eq chatId }.forUpdate().firstOrNull()
        ?: return com.maodouchat.server.repository.GroupMemberMutationResult.CHAT_NOT_FOUND
    if (!chat[Chats.isGroup]) return com.maodouchat.server.repository.GroupMemberMutationResult.NOT_GROUP
    val participants = ChatParticipants.selectAll().where { ChatParticipants.chatId eq chatId }.toList()
    val actor = participants.firstOrNull { it[ChatParticipants.userId] == actorId }
        ?: return com.maodouchat.server.repository.GroupMemberMutationResult.ACTOR_NOT_PARTICIPANT
    val target = participants.firstOrNull { it[ChatParticipants.userId] == targetUserId }
        ?: return com.maodouchat.server.repository.GroupMemberMutationResult.TARGET_NOT_PARTICIPANT
    val actorRole = actor[ChatParticipants.role]
    val targetRole = target[ChatParticipants.role]
    if (actorRole !in ADMIN_ROLES) return com.maodouchat.server.repository.GroupMemberMutationResult.FORBIDDEN
    if (actorId == targetUserId) return com.maodouchat.server.repository.GroupMemberMutationResult.SELF_NOT_ALLOWED
    if (targetRole == ROLE_OWNER) return com.maodouchat.server.repository.GroupMemberMutationResult.OWNER_PROTECTED
    if (actorRole == ROLE_ADMIN && targetRole == ROLE_ADMIN) {
        return com.maodouchat.server.repository.GroupMemberMutationResult.PEER_ADMIN_PROTECTED
    }

    ChatUserSettings.deleteWhere {
        (ChatUserSettings.chatId eq chatId) and (ChatUserSettings.userId eq targetUserId)
    }
    deleteMemberScopedDataInTx(chatId, targetUserId)
    val deleted = ChatParticipants.deleteWhere {
        (ChatParticipants.chatId eq chatId) and (ChatParticipants.userId eq targetUserId)
    }
    if (deleted != 1) return com.maodouchat.server.repository.GroupMemberMutationResult.TARGET_NOT_PARTICIPANT
    Chats.update({ Chats.id eq chatId }) {
        it[memberRevision] = chat[Chats.memberRevision] + 1
    }
    insertAuditInTx(chatId, actorId, "MEMBER_REMOVED", targetUserId)
    recordConversationSyncEventInTx(
        isGroup = true,
        conversationId = chatId,
        payloadRef = UserEventPayloadRef.MEMBERSHIP_CHANGED,
    )
    return com.maodouchat.server.repository.GroupMemberMutationResult.UPDATED
}


suspend fun GroupMembershipRepository.updateRole(
    chatId: String,
    actorId: String,
    targetUserId: String,
    role: String,
    requireBotDeliverable: Boolean = false,
): com.maodouchat.server.repository.GroupMemberMutationResult = serverTransaction {
    updateRoleInTx(chatId, actorId, targetUserId, role, requireBotDeliverable)
}

internal fun GroupMembershipRepository.updateRoleInTx(
    chatId: String,
    actorId: String,
    targetUserId: String,
    role: String,
    requireBotDeliverable: Boolean = false,
): com.maodouchat.server.repository.GroupMemberMutationResult {
    if (role !in MUTABLE_MEMBER_ROLES) return com.maodouchat.server.repository.GroupMemberMutationResult.FORBIDDEN
    if (requireBotDeliverable && !BotRepository.isBotDeliverableInTx(actorId, System.currentTimeMillis())) {
        return com.maodouchat.server.repository.GroupMemberMutationResult.FORBIDDEN
    }
    val chat = Chats.selectAll().where { Chats.id eq chatId }.forUpdate().firstOrNull()
        ?: return com.maodouchat.server.repository.GroupMemberMutationResult.CHAT_NOT_FOUND
    if (!chat[Chats.isGroup]) return com.maodouchat.server.repository.GroupMemberMutationResult.NOT_GROUP
    val participants = ChatParticipants.selectAll().where { ChatParticipants.chatId eq chatId }.toList()
    val actor = participants.firstOrNull { it[ChatParticipants.userId] == actorId }
        ?: return com.maodouchat.server.repository.GroupMemberMutationResult.ACTOR_NOT_PARTICIPANT
    if (actor[ChatParticipants.role] != ROLE_OWNER) return com.maodouchat.server.repository.GroupMemberMutationResult.FORBIDDEN
    if (actorId == targetUserId) return com.maodouchat.server.repository.GroupMemberMutationResult.SELF_NOT_ALLOWED
    if (participants.none { it[ChatParticipants.userId] == targetUserId }) {
        return com.maodouchat.server.repository.GroupMemberMutationResult.TARGET_NOT_PARTICIPANT
    }
    val updated = ChatParticipants.update({
        (ChatParticipants.chatId eq chatId) and (ChatParticipants.userId eq targetUserId)
    }) { it[ChatParticipants.role] = role }
    if (updated != 1) return com.maodouchat.server.repository.GroupMemberMutationResult.TARGET_NOT_PARTICIPANT
    Chats.update({ Chats.id eq chatId }) {
        it[memberRevision] = chat[Chats.memberRevision] + 1
    }
    insertAuditInTx(
        chatId,
        actorId,
        if (role == ROLE_ADMIN) "MEMBER_PROMOTED" else "MEMBER_DEMOTED",
        targetUserId,
    )
    recordConversationSyncEventInTx(
        isGroup = true,
        conversationId = chatId,
        payloadRef = UserEventPayloadRef.MEMBERSHIP_CHANGED,
    )
    return com.maodouchat.server.repository.GroupMemberMutationResult.UPDATED
}


suspend fun GroupMembershipRepository.transferOwnership(
    chatId: String,
    ownerId: String,
    targetUserId: String,
): com.maodouchat.server.repository.TransferOwnershipResult = serverTransaction {
    transferOwnershipInTx(chatId, ownerId, targetUserId)
}

internal fun GroupMembershipRepository.transferOwnershipInTx(
    chatId: String,
    ownerId: String,
    targetUserId: String,
): com.maodouchat.server.repository.TransferOwnershipResult {
    if (ownerId == targetUserId) return com.maodouchat.server.repository.TransferOwnershipResult.SAME_USER
    val chat = Chats.selectAll().where { Chats.id eq chatId }.forUpdate().firstOrNull()
        ?: return com.maodouchat.server.repository.TransferOwnershipResult.CHAT_NOT_FOUND
    if (!chat[Chats.isGroup]) return com.maodouchat.server.repository.TransferOwnershipResult.NOT_GROUP
    val participants = ChatParticipants.selectAll().where { ChatParticipants.chatId eq chatId }.toList()
    val owner = participants.firstOrNull { it[ChatParticipants.userId] == ownerId }
        ?: return com.maodouchat.server.repository.TransferOwnershipResult.NOT_OWNER
    if (owner[ChatParticipants.role] != ROLE_OWNER) return com.maodouchat.server.repository.TransferOwnershipResult.NOT_OWNER
    if (participants.none { it[ChatParticipants.userId] == targetUserId }) {
        return com.maodouchat.server.repository.TransferOwnershipResult.TARGET_NOT_PARTICIPANT
    }
    val targetUser = Users.selectAll().where { Users.id eq targetUserId }.firstOrNull()
    if (targetUser == null || targetUser[Users.deletedAt] != null) {
        return com.maodouchat.server.repository.TransferOwnershipResult.TARGET_DEACTIVATED
    }
    // 群主不得把所有权转给 Bot 账号，避免群无人类可管理。
    if (BotApps.selectAll().where { BotApps.id eq targetUserId }.limit(1).firstOrNull() != null) {
        return com.maodouchat.server.repository.TransferOwnershipResult.TARGET_IS_BOT
    }
    ChatParticipants.update({
        (ChatParticipants.chatId eq chatId) and (ChatParticipants.userId eq ownerId)
    }) { it[role] = ROLE_ADMIN }
    ChatParticipants.update({
        (ChatParticipants.chatId eq chatId) and (ChatParticipants.userId eq targetUserId)
    }) { it[role] = ROLE_OWNER }
    Chats.update({ Chats.id eq chatId }) {
        it[memberRevision] = chat[Chats.memberRevision] + 1
    }
    insertAuditInTx(chatId, ownerId, "OWNERSHIP_TRANSFERRED", targetUserId)
    recordConversationSyncEventInTx(
        isGroup = true,
        conversationId = chatId,
        payloadRef = UserEventPayloadRef.MEMBERSHIP_CHANGED,
    )
    return com.maodouchat.server.repository.TransferOwnershipResult.TRANSFERRED
}
