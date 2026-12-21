package com.maodouchat.server.repository

import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.model.ChatType
import com.maodouchat.server.service.isUniqueViolation
import org.jetbrains.exposed.exceptions.ExposedSQLException
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.neq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.select
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update

internal val CHANNEL_USERNAME_REGEX = Regex("^[a-z0-9_-]{3,50}$")

data class PublicChannelMetadata(
    val id: String,
    val username: String,
    val name: String,
    val description: String?,
    val avatar: String?,
    val subscriberCount: Int,
    val isEncrypted: Boolean = true,
)

data class ChannelJoinResult(
    val chatId: String,
    val newlyJoined: Boolean,
    val blocked: Boolean = false,
    val limitExceeded: Boolean = false,
    val memberRevisionAfter: Long? = null,
    val recipientsAfter: List<String> = emptyList(),
)

sealed interface ChannelUsernameUpdateResult {
    data class Updated(val username: String?) : ChannelUsernameUpdateResult
    data object ChatNotFound : ChannelUsernameUpdateResult
    data object NotChannel : ChannelUsernameUpdateResult
    data object ActorNotParticipant : ChannelUsernameUpdateResult
    data object Forbidden : ChannelUsernameUpdateResult
    data object Taken : ChannelUsernameUpdateResult
}

/** 频道公开 @username 查询、自助订阅及管理员写入口的事务边界。 */
class ChannelSubscriptionRepository(
    private val invitationRepository: GroupInvitationRepository = GroupInvitationRepository(),
) {
    /** 仅查询公开元数据，不触碰 lastMessage / participants / groupInviteToken。 */
    suspend fun findPublicChannel(username: String): PublicChannelMetadata? {
        val normalized = username.trim().lowercase().removePrefix("@")
        if (!CHANNEL_USERNAME_REGEX.matches(normalized)) return null
        return serverTransaction {
            val chat = Chats.select(
                Chats.id,
                Chats.channelUsername,
                Chats.groupName,
                Chats.groupAnnouncement,
                Chats.groupAvatar,
            ).where {
                (Chats.channelUsername eq normalized) and (Chats.chatType eq ChatType.CHANNEL)
            }.limit(1).firstOrNull() ?: return@serverTransaction null

            val chatId = chat[Chats.id]
            val subscriberCount = ChatParticipants.select(ChatParticipants.userId)
                .where { ChatParticipants.chatId eq chatId }
                .count()
                .toInt()
            PublicChannelMetadata(
                id = chatId,
                username = normalized,
                name = chat[Chats.groupName].orEmpty(),
                description = chat[Chats.groupAnnouncement],
                avatar = chat[Chats.groupAvatar],
                subscriberCount = subscriberCount,
                isEncrypted = true,
            )
        }
    }

    /**
     * 频道自助订阅；锁序：Users -> Chats(forUpdate) -> ChatParticipants。
     */
    suspend fun joinChannel(username: String, userId: String, maxSubscribers: Int): ChannelJoinResult? {
        val normalized = username.trim().lowercase().removePrefix("@")
        if (!CHANNEL_USERNAME_REGEX.matches(normalized)) return null
        return serverTransaction {
            val joiner = invitationRepository.lockUsers(listOf(userId)).firstOrNull()
            if (joiner == null || joiner[Users.deletedAt] != null) return@serverTransaction null

            val chat = Chats.selectAll()
                .where { (Chats.channelUsername eq normalized) and (Chats.chatType eq ChatType.CHANNEL) }
                .forUpdate()
                .limit(1)
                .firstOrNull() ?: return@serverTransaction null

            val chatId = chat[Chats.id]
            val alreadyMember = ChatParticipants.selectAll()
                .where { (ChatParticipants.chatId eq chatId) and (ChatParticipants.userId eq userId) }
                .limit(1)
                .any()
            if (alreadyMember) {
                return@serverTransaction ChannelJoinResult(chatId = chatId, newlyJoined = false)
            }

            val memberIds = ChatParticipants.select(ChatParticipants.userId)
                .where { ChatParticipants.chatId eq chatId }
                .map { it[ChatParticipants.userId] }
            if (invitationRepository.hasBlockedCandidate(memberIds.toSet(), listOf(userId))) {
                return@serverTransaction ChannelJoinResult(chatId = chatId, newlyJoined = false, blocked = true)
            }
            if (memberIds.size >= maxSubscribers) {
                return@serverTransaction ChannelJoinResult(chatId = chatId, newlyJoined = false, limitExceeded = true)
            }

            val now = System.currentTimeMillis()
            ChatParticipants.insert {
                it[ChatParticipants.chatId] = chatId
                it[ChatParticipants.userId] = userId
                it[role] = "MEMBER"
                it[joinedAt] = now
            }
            val nextRevision = chat[Chats.memberRevision] + 1
            Chats.update({ Chats.id eq chatId }) {
                it[memberRevision] = nextRevision
            }
            GroupMutationTransaction.insertAudit(chatId, userId, "MEMBER_JOINED", userId)
            ChannelJoinResult(
                chatId = chatId,
                newlyJoined = true,
                memberRevisionAfter = nextRevision,
                recipientsAfter = memberIds + userId,
            )
        }
    }

    /**
     * 设置或清空频道 @username（仅 CHANNEL + OWNER/ADMIN）；
     * 锁序：Users -> Chats(forUpdate) -> ChatParticipants。
     */
    suspend fun updateChannelUsername(
        chatId: String,
        actorId: String,
        username: String?,
    ): ChannelUsernameUpdateResult = try {
        serverTransaction {
            val actor = invitationRepository.lockUsers(listOf(actorId)).firstOrNull()
            if (actor == null || actor[Users.deletedAt] != null) {
                return@serverTransaction ChannelUsernameUpdateResult.Forbidden
            }
            val chat = Chats.selectAll()
                .where { Chats.id eq chatId }
                .forUpdate()
                .firstOrNull() ?: return@serverTransaction ChannelUsernameUpdateResult.ChatNotFound
            if (chat[Chats.chatType] != ChatType.CHANNEL) {
                return@serverTransaction ChannelUsernameUpdateResult.NotChannel
            }
            val role = ChatParticipants.selectAll()
                .where { (ChatParticipants.chatId eq chatId) and (ChatParticipants.userId eq actorId) }
                .firstOrNull()
                ?.get(ChatParticipants.role)
                ?: return@serverTransaction ChannelUsernameUpdateResult.ActorNotParticipant
            if (role !in GroupMutationTransaction.ADMIN_ROLES) {
                return@serverTransaction ChannelUsernameUpdateResult.Forbidden
            }
            if (username != null) {
                val conflict = Chats.select(Chats.id)
                    .where { (Chats.channelUsername eq username) and (Chats.id neq chatId) }
                    .limit(1)
                    .any()
                if (conflict) return@serverTransaction ChannelUsernameUpdateResult.Taken
            }
            val nextRevision = chat[Chats.memberRevision] + 1
            Chats.update({ Chats.id eq chatId }) {
                it[channelUsername] = username
                it[memberRevision] = nextRevision
            }
            GroupMutationTransaction.insertAudit(chatId, actorId, "CHANNEL_USERNAME_UPDATED")
            ChannelUsernameUpdateResult.Updated(username)
        }
    } catch (conflict: ExposedSQLException) {
        if (isUniqueViolation(conflict)) ChannelUsernameUpdateResult.Taken else throw conflict
    }
}
