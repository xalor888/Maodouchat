package com.maodouchat.server.repository

import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.service.CacheService
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.statements.UpdateBuilder
import org.jetbrains.exposed.sql.update

/** 群资料管理字段：名称与公告（走 updateAdminField 公共路径）。 */

suspend fun GroupProfileRepository.updateName(
    chatId: String,
    actorId: String,
    name: String,
    requireBotDeliverable: Boolean = false,
): GroupMemberMutationResult = updateAdminField(
    chatId = chatId,
    actorId = actorId,
    requireBotDeliverable = requireBotDeliverable,
    auditAction = "GROUP_RENAMED",
) {
    it[Chats.groupName] = name
}

suspend fun GroupProfileRepository.updateAnnouncement(
    chatId: String,
    actorId: String,
    announcement: String?,
    requireBotDeliverable: Boolean = false,
): GroupMemberMutationResult = updateAdminField(
    chatId = chatId,
    actorId = actorId,
    requireBotDeliverable = requireBotDeliverable,
    auditAction = "ANNOUNCEMENT_UPDATED",
) {
    it[Chats.groupAnnouncement] = announcement
}

suspend fun GroupProfileRepository.updateMemberLimit(
    chatId: String,
    actorId: String,
    memberLimit: Int,
    requireBotDeliverable: Boolean = false,
): GroupMemberMutationResult = updateAdminField(
    chatId = chatId,
    actorId = actorId,
    requireBotDeliverable = requireBotDeliverable,
    auditAction = "MEMBER_LIMIT_UPDATED",
) {
    it[Chats.memberLimit] = memberLimit
}

internal suspend fun GroupProfileRepository.updateAdminField(
    chatId: String,
    actorId: String,
    requireBotDeliverable: Boolean,
    auditAction: String,
    mutate: (UpdateBuilder<Int>) -> Unit,
): GroupMemberMutationResult = serverTransaction {
    if (requireBotDeliverable && !BotRepository.isBotDeliverableInTx(actorId, System.currentTimeMillis())) {
        return@serverTransaction GroupMemberMutationResult.FORBIDDEN
    }
    val access = GroupMutationTransaction.lockForAdmin(chatId, actorId)
    if (access is Denied) return@serverTransaction access.result
    val chat = (access as Allowed).chat
    Chats.update({ Chats.id eq chatId }) { statement ->
        mutate(statement)
        statement[Chats.memberRevision] = chat[Chats.memberRevision] + 1
    }
    GroupMutationTransaction.insertAudit(chatId, actorId, auditAction)
    recordConversationSyncEventInTx(
        isGroup = true,
        conversationId = chatId,
        payloadRef = UserEventPayloadRef.METADATA_CHANGED,
    )
    GroupMemberMutationResult.UPDATED
}.also { result ->
    if (result == GroupMemberMutationResult.UPDATED) CacheService.invalidatePublicChannelsIfActive()
}
