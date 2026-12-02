package com.maodouchat.server.repository

import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction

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

fun GroupProfileRepository.dissolveGroup(
    chatId: String,
    actorId: String,
): DissolveGroupOutcome = transaction {
    val chat = Chats.selectAll().where { Chats.id eq chatId }.forUpdate().firstOrNull()
        ?: return@transaction DissolveGroupOutcome.CHAT_NOT_FOUND
    if (!chat[Chats.isGroup]) return@transaction DissolveGroupOutcome.NOT_GROUP
    val participants = ChatParticipants.selectAll()
        .where { ChatParticipants.chatId eq chatId }
        .toList()
    val actor = participants.firstOrNull { it[ChatParticipants.userId] == actorId }
        ?: return@transaction DissolveGroupOutcome.ACTOR_NOT_MEMBER
    if (actor[ChatParticipants.role] != ROLE_OWNER) {
        return@transaction DissolveGroupOutcome.NOT_OWNER
    }
    val recipientIds = participants.map { it[ChatParticipants.userId] }
    val deletedAttachmentIds = ConversationStateDeletion.deleteConversation(chatId)
    DissolveGroupOutcome.DISSOLVED(
        recipientIds = recipientIds,
        memberRevisionAfter = chat[Chats.memberRevision] + 1,
        deletedAttachmentIds = deletedAttachmentIds,
        deletedGroupAvatarUrl = chat[Chats.groupAvatar],
    )
}
