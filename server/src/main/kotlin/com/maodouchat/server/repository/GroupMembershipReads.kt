package com.maodouchat.server.repository

import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.serverTransaction
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq

/** 群成员只读：成员 id、revision、行锁。 */

/** 成员 id 查询收敛至只读边界 ConversationParticipantRepository。 */
internal fun GroupMembershipRepository.participantIds(chatId: String): List<String> =
    participantQuery.participantIdsInTx(chatId)

suspend fun GroupMembershipRepository.memberRevision(chatId: String): Long? = serverTransaction {
    memberRevisionInTx(chatId)
}

internal fun GroupMembershipRepository.memberRevisionInTx(chatId: String): Long? =
    Chats.select(Chats.memberRevision)
        .where { Chats.id eq chatId }
        .firstOrNull()
        ?.get(Chats.memberRevision)

internal fun GroupMembershipRepository.lockChatInTx(chatId: String) {
    Chats.select(Chats.id).where { Chats.id eq chatId }.forUpdate().firstOrNull()
}
