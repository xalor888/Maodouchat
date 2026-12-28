package com.maodouchat.server.repository

import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.service.CacheService
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.update

/** 群头像变更：设置与清除（走 mutateAvatar 公共路径）。 */

suspend fun GroupProfileRepository.updateAvatar(
    chatId: String,
    actorId: String,
    avatarUrl: String,
    requireBotDeliverable: Boolean = false,
): GroupAvatarMutationResult = mutateAvatar(
    chatId = chatId,
    actorId = actorId,
    requireBotDeliverable = requireBotDeliverable,
    auditAction = "AVATAR_UPDATED",
    avatarUrl = avatarUrl,
)

suspend fun GroupProfileRepository.clearAvatar(
    chatId: String,
    actorId: String,
    requireBotDeliverable: Boolean = false,
): GroupAvatarMutationResult = mutateAvatar(
    chatId = chatId,
    actorId = actorId,
    requireBotDeliverable = requireBotDeliverable,
    auditAction = "AVATAR_CLEARED",
    avatarUrl = null,
)

internal suspend fun GroupProfileRepository.mutateAvatar(
    chatId: String,
    actorId: String,
    requireBotDeliverable: Boolean,
    auditAction: String,
    avatarUrl: String?,
): GroupAvatarMutationResult = serverTransaction {
    if (requireBotDeliverable && !BotRepository.isBotDeliverableInTx(actorId, System.currentTimeMillis())) {
        return@serverTransaction GroupAvatarMutationResult(GroupMemberMutationResult.FORBIDDEN)
    }
    val access = GroupMutationTransaction.lockForAdmin(chatId, actorId)
    if (access is Denied) {
        return@serverTransaction GroupAvatarMutationResult(access.result)
    }
    val chat = (access as Allowed).chat
    val previous = chat[Chats.groupAvatar]
    Chats.update({ Chats.id eq chatId }) {
        it[Chats.groupAvatar] = avatarUrl
        it[Chats.memberRevision] = chat[Chats.memberRevision] + 1
    }
    GroupMutationTransaction.insertAudit(chatId, actorId, auditAction)
    recordConversationSyncEventInTx(
        isGroup = true,
        conversationId = chatId,
        payloadRef = UserEventPayloadRef.METADATA_CHANGED,
    )
    GroupAvatarMutationResult(GroupMemberMutationResult.UPDATED, previous)
}.also { outcome ->
    if (outcome.result == GroupMemberMutationResult.UPDATED) CacheService.invalidatePublicChannelsIfActive()
}
