package com.maodouchat.server.repository

import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.serverTransaction
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.select

/** Database references used by account cleanup and orphaned group-avatar collection. */
class GroupMediaReferenceRepository {
    suspend fun avatarUrlsForParticipant(userId: String): List<String> = serverTransaction {
        avatarUrlsForParticipantInTx(userId)
    }

    internal fun avatarUrlsForParticipantInTx(userId: String): List<String> =
        (ChatParticipants innerJoin Chats)
            .select(Chats.groupAvatar)
            .where { (ChatParticipants.userId eq userId) and (Chats.isGroup eq true) }
            .mapNotNull { it[Chats.groupAvatar] }
            .distinct()

    suspend fun isAvatarUrlReferenced(url: String): Boolean = serverTransaction {
        Chats.select(Chats.id).where { Chats.groupAvatar eq url }.limit(1).any()
    }

    suspend fun allReferencedAvatarFilenames(): Set<String> = serverTransaction {
        Chats.select(Chats.groupAvatar).mapNotNullTo(linkedSetOf()) { row ->
            row[Chats.groupAvatar]?.substringAfterLast('/')
        }
    }
}
