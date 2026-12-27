package com.maodouchat.server.service

import com.maodouchat.server.model.GroupInvitationDto
import com.maodouchat.server.repository.GroupInviteAcceptOutcome
import com.maodouchat.server.repository.GroupInviteMutationResult
import com.maodouchat.server.repository.GroupInviteResult
import com.maodouchat.server.repository.GroupInvitationRepository
import com.maodouchat.server.repository.GroupMemberMutationResult
import com.maodouchat.server.repository.JoinGroupInviteResult
import com.maodouchat.server.repository.accept
import com.maodouchat.server.repository.adminRevokeTokens
import com.maodouchat.server.repository.cancel
import com.maodouchat.server.repository.configureToken
import com.maodouchat.server.repository.consumeToken
import com.maodouchat.server.repository.decline
import com.maodouchat.server.repository.get
import com.maodouchat.server.repository.inviteMembers
import com.maodouchat.server.repository.inviteMembersInTx
import com.maodouchat.server.repository.listForChat
import com.maodouchat.server.repository.listIncoming
import com.maodouchat.server.repository.revokeToken

/**
 * B05 子项 2：群邀请创建、轮换、接受、拒绝、撤销与过期的统一入口（domain facade）。
 *
 * 邀请状态机（含 invite-link token）全部经由本服务收敛，底层 SQL 边界在
 * [GroupInvitationRepository]。接受/链接加入产生的成员新增与 revision 递增由仓库内
 * 原子完成，本层保持薄委托以与 GroupMembershipService 的分层一致。
 */
class GroupInvitationService(
    private val invitationRepository: GroupInvitationRepository = GroupInvitationRepository(),
) {
    suspend fun inviteMembers(
        chatId: String,
        actorId: String,
        requestedUserIds: List<String>,
        maxMembers: Int,
    ): GroupInviteResult = invitationRepository.inviteMembers(chatId, actorId, requestedUserIds, maxMembers)

    internal fun inviteMembersInTx(
        chatId: String,
        actorId: String,
        requestedUserIds: List<String>,
        maxMembers: Int,
    ): GroupInviteResult = invitationRepository.inviteMembersInTx(chatId, actorId, requestedUserIds, maxMembers)

    suspend fun cancel(inviteId: String, actorId: String): Boolean =
        invitationRepository.cancel(inviteId, actorId)

    suspend fun accept(inviteId: String, userId: String, maxMembers: Int): GroupInviteAcceptOutcome =
        invitationRepository.accept(inviteId, userId, maxMembers)

    suspend fun decline(inviteId: String, userId: String): Boolean =
        invitationRepository.decline(inviteId, userId)

    suspend fun listIncoming(userId: String): List<GroupInvitationDto> =
        invitationRepository.listIncoming(userId)

    suspend fun listForChat(chatId: String): List<GroupInvitationDto> =
        invitationRepository.listForChat(chatId)

    suspend fun get(inviteId: String): GroupInvitationDto? =
        invitationRepository.get(inviteId)

    suspend fun configureToken(
        chatId: String,
        actorId: String,
        rotate: Boolean,
        expiresAt: Long,
        maxUses: Int,
        requireBotDeliverable: Boolean = false,
    ): GroupInviteMutationResult =
        invitationRepository.configureToken(chatId, actorId, rotate, expiresAt, maxUses, requireBotDeliverable)

    suspend fun revokeToken(
        chatId: String,
        actorId: String,
        requireBotDeliverable: Boolean = false,
    ): GroupMemberMutationResult =
        invitationRepository.revokeToken(chatId, actorId, requireBotDeliverable)

    suspend fun consumeToken(token: String, userId: String, maxMembers: Int): JoinGroupInviteResult? =
        invitationRepository.consumeToken(token, userId, maxMembers)

    suspend fun adminRevokeTokens(chatIds: List<String>): List<String> =
        invitationRepository.adminRevokeTokens(chatIds)
}
