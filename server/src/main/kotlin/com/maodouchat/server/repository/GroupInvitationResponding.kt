package com.maodouchat.server.repository

// 群邀请响应簇：接受、拒绝（原 GroupInvitationLifecycle 扩展按域拆出，零行为改动）。

import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.GroupInvitations
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.tx.withSerializationRetrySuspend
import com.maodouchat.server.model.ChatType
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update

suspend fun GroupInvitationRepository.accept(inviteId: String, userId: String, maxMembers: Int): GroupInviteAcceptOutcome = withSerializationRetrySuspend {
    serverTransaction {
        // 全局锁序 Users → Chats → Invitations。先锁用户行与会话行，
        // 再锁邀请行，与 inviteMembers（Users → Chats → Invitations）一致，
        // 消除接受邀请与发起邀请交叉持锁时的 AB-BA 死锁。
        // 先无锁读邀请做存在性/归属/状态检查（保持原有错误优先级），
        // 拿到 chatId 后按全局锁序加锁，锁后复查状态保证原子性。
        val invitePreview = GroupInvitations.selectAll().where { GroupInvitations.id eq inviteId }
            .firstOrNull()
            ?: return@serverTransaction GroupInviteAcceptOutcome(GroupInviteAcceptResult.NOT_FOUND)
        if (invitePreview[GroupInvitations.userId] != userId) {
            return@serverTransaction GroupInviteAcceptOutcome(GroupInviteAcceptResult.NOT_INVITEE)
        }
        if (invitePreview[GroupInvitations.status] != STATUS_PENDING) {
            return@serverTransaction GroupInviteAcceptOutcome(GroupInviteAcceptResult.NOT_PENDING)
        }
        val chatId = invitePreview[GroupInvitations.chatId]
        val user = Users.selectAll().where { Users.id eq userId }.forUpdate().firstOrNull()
        if (user == null || user[Users.deletedAt] != null) {
            return@serverTransaction GroupInviteAcceptOutcome(GroupInviteAcceptResult.USER_DEACTIVATED)
        }
        val chat = Chats.selectAll().where { Chats.id eq chatId }.forUpdate().firstOrNull()
            ?: return@serverTransaction GroupInviteAcceptOutcome(GroupInviteAcceptResult.CHAT_NOT_FOUND)
        if (!chat[Chats.isGroup]) return@serverTransaction GroupInviteAcceptOutcome(GroupInviteAcceptResult.NOT_GROUP)
        if (chat[Chats.chatType] == ChatType.CHANNEL) {
            return@serverTransaction GroupInviteAcceptOutcome(GroupInviteAcceptResult.CHANNEL_NOT_SUPPORTED)
        }
        val invite = GroupInvitations.selectAll().where { GroupInvitations.id eq inviteId }
            .forUpdate().firstOrNull()
            ?: return@serverTransaction GroupInviteAcceptOutcome(GroupInviteAcceptResult.NOT_FOUND)
        val participants = ChatParticipants.selectAll().where { ChatParticipants.chatId eq chatId }.toList()
        if (participants.any { it[ChatParticipants.userId] == userId }) {
            markInvite(inviteId, STATUS_ACCEPTED)
            return@serverTransaction GroupInviteAcceptOutcome(
                GroupInviteAcceptResult.ALREADY_MEMBER,
                chatId = chatId,
                memberRevisionAfter = chat[Chats.memberRevision],
                recipientsAfter = participants.map { it[ChatParticipants.userId] },
            )
        }
        if (participants.size >= effectiveGroupMemberLimit(chat, maxMembers)) {
            return@serverTransaction GroupInviteAcceptOutcome(GroupInviteAcceptResult.MEMBER_LIMIT_EXCEEDED)
        }
        val existingIds = participants.mapTo(linkedSetOf()) { it[ChatParticipants.userId] }
        if (hasBlockedCandidate(existingIds, listOf(userId))) {
            return@serverTransaction GroupInviteAcceptOutcome(GroupInviteAcceptResult.BLOCKED)
        }
        val now = System.currentTimeMillis()
        ChatParticipants.insert {
            it[ChatParticipants.chatId] = chatId
            it[ChatParticipants.userId] = userId
            it[role] = "MEMBER"
            it[joinedAt] = now
        }
        Chats.update({ Chats.id eq chatId }) {
            it[memberRevision] = chat[Chats.memberRevision] + 1
        }
        markInvite(inviteId, STATUS_ACCEPTED, now)
        GroupMutationTransaction.insertAudit(chatId, userId, "MEMBER_JOINED", userId)
        recordConversationSyncEventInTx(
            isGroup = true,
            conversationId = chatId,
            payloadRef = UserEventPayloadRef.MEMBERSHIP_CHANGED,
            nowMs = now,
        )
        GroupInviteAcceptOutcome(
            GroupInviteAcceptResult.ACCEPTED,
            chatId = chatId,
            memberRevisionAfter = chat[Chats.memberRevision] + 1,
            recipientsAfter = existingIds.toList() + userId,
        )
    }
}


suspend fun GroupInvitationRepository.decline(inviteId: String, userId: String): Boolean = serverTransaction {
    GroupInvitations.update({
        (GroupInvitations.id eq inviteId) and
            (GroupInvitations.userId eq userId) and
            (GroupInvitations.status eq STATUS_PENDING)
    }) {
        it[status] = STATUS_DECLINED
        it[updatedAt] = System.currentTimeMillis()
    } > 0
}
