package com.maodouchat.server.service

import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.repository.GroupMembershipRepository
import com.maodouchat.server.repository.addMembersInTx
import com.maodouchat.server.repository.addOwnedBotInTx
import com.maodouchat.server.repository.lockChatInTx
import com.maodouchat.server.repository.memberRevisionInTx
import com.maodouchat.server.repository.participantIds
import com.maodouchat.server.repository.removeMemberInTx
import com.maodouchat.server.repository.transferOwnershipInTx
import com.maodouchat.server.repository.updateRoleInTx

/**
 * B05 子项 1：群成员/角色/转让操作的唯一入口（domain facade）。
 *
 * 所有成员增删、角色调整、群主转让统一经由本服务，集中协调「变更前收件人集合 +
 * 变更后 memberRevision」，供消息层在提交后挂接 sender-key 纪元失效与 WS/Push 广播。
 * 底层 SQL 边界仍在 [GroupMembershipRepository]。
 */
class GroupMembershipService(
    private val membershipRepository: GroupMembershipRepository,
) {
    suspend fun addMembers(
        chatId: String,
        actorId: String,
        requestedUserIds: List<String>,
        maxMembers: Int,
        requireBotDeliverable: Boolean = false,
    ): AddMembersCommit = serverTransaction {
        val (result, recipientsBefore, revisionAfter) = mutateLockedInTx(chatId) {
            membershipRepository.addMembersInTx(chatId, actorId, requestedUserIds, maxMembers, requireBotDeliverable)
        }
        AddMembersCommit(result, recipientsBefore, revisionAfter)
    }

    suspend fun addOwnedBot(
        chatId: String,
        actorId: String,
        botId: String,
        maxMembers: Int,
    ): AddOwnedBotCommit = serverTransaction {
        val (result, recipientsBefore, revisionAfter) = mutateLockedInTx(chatId) {
            membershipRepository.addOwnedBotInTx(chatId, actorId, botId, maxMembers)
        }
        AddOwnedBotCommit(result, recipientsBefore, revisionAfter)
    }

    suspend fun removeMember(
        chatId: String,
        actorId: String,
        targetUserId: String,
        requireBotDeliverable: Boolean = false,
    ): MutationCommit = serverTransaction {
        val (result, recipientsBefore, revisionAfter) = mutateLockedInTx(chatId) {
            membershipRepository.removeMemberInTx(chatId, actorId, targetUserId, requireBotDeliverable)
        }
        MutationCommit(result, recipientsBefore, revisionAfter)
    }

    suspend fun updateRole(
        chatId: String,
        ownerId: String,
        targetUserId: String,
        role: String,
        requireBotDeliverable: Boolean = false,
    ): MutationCommit = serverTransaction {
        val (result, recipientsBefore, revisionAfter) = mutateLockedInTx(chatId) {
            membershipRepository.updateRoleInTx(chatId, ownerId, targetUserId, role, requireBotDeliverable)
        }
        MutationCommit(result, recipientsBefore, revisionAfter)
    }

    suspend fun transferOwnership(
        chatId: String,
        ownerId: String,
        targetUserId: String,
    ): OwnershipCommit = serverTransaction {
        val (result, recipientsBefore, revisionAfter) = mutateLockedInTx(chatId) {
            membershipRepository.transferOwnershipInTx(chatId, ownerId, targetUserId)
        }
        OwnershipCommit(result, recipientsBefore, revisionAfter)
    }

    private fun <T> mutateLockedInTx(
        chatId: String,
        operation: () -> T,
    ): Triple<T, List<String>, Long?> {
        membershipRepository.lockChatInTx(chatId)
        val recipientsBefore = membershipRepository.participantIds(chatId)
        val result = operation()
        return Triple(result, recipientsBefore, membershipRepository.memberRevisionInTx(chatId))
    }
}
