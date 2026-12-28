package com.maodouchat.server.repository

import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.service.CacheService
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.selectAll
import kotlinx.coroutines.Dispatchers

/** 群主解散群聊：权限校验 + 整会话级联删除，返回事务外清理磁盘与实时广播所需快照。 */
sealed interface DissolveGroupOutcome {
    data object CHAT_NOT_FOUND : DissolveGroupOutcome
    data object NOT_GROUP : DissolveGroupOutcome
    data object ACTOR_NOT_MEMBER : DissolveGroupOutcome
    data object NOT_OWNER : DissolveGroupOutcome

    data class DISSOLVED(
        val recipientIds: List<String>,
        val memberRevisionAfter: Long,
        val deletedAttachmentIds: List<String>,
        val deletedGroupAvatarUrl: String?,
    ) : DissolveGroupOutcome
}

suspend fun GroupProfileRepository.dissolveGroup(
    chatId: String,
    actorId: String,
): DissolveGroupOutcome = serverTransaction {
    val chat = Chats.selectAll().where { Chats.id eq chatId }.forUpdate().firstOrNull()
        ?: return@serverTransaction DissolveGroupOutcome.CHAT_NOT_FOUND
    if (!chat[Chats.isGroup]) return@serverTransaction DissolveGroupOutcome.NOT_GROUP
    val participants = ChatParticipants.selectAll()
        .where { ChatParticipants.chatId eq chatId }
        .toList()
    val actor = participants.firstOrNull { it[ChatParticipants.userId] == actorId }
        ?: return@serverTransaction DissolveGroupOutcome.ACTOR_NOT_MEMBER
    if (actor[ChatParticipants.role] != ROLE_OWNER) {
        return@serverTransaction DissolveGroupOutcome.NOT_OWNER
    }
    val recipientIds = participants.map { it[ChatParticipants.userId] }
    val deletedAttachmentIds = ConversationStateDeletion.deleteConversation(chatId)
    DissolveGroupOutcome.DISSOLVED(
        recipientIds = recipientIds,
        memberRevisionAfter = chat[Chats.memberRevision] + 1,
        deletedAttachmentIds = deletedAttachmentIds,
        deletedGroupAvatarUrl = chat[Chats.groupAvatar],
    )
}.also { outcome ->
    if (outcome is DissolveGroupOutcome.DISSOLVED) CacheService.invalidatePublicChannelsIfActive()
}
