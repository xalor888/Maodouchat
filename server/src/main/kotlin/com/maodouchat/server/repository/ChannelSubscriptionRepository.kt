package com.maodouchat.server.repository

import com.maodouchat.server.db.BlockedUsers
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
import org.jetbrains.exposed.sql.exists
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.or
import org.jetbrains.exposed.sql.select
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update

internal val CHANNEL_USERNAME_REGEX = Regex("^[a-z0-9_-]{3,50}$")

private fun normalizeChannelUsername(raw: String?): String? = raw
    ?.trim()
    ?.lowercase()
    ?.removePrefix("@")
    ?.takeIf(String::isNotEmpty)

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
    data class Updated(val username: String?, val changed: Boolean = true) : ChannelUsernameUpdateResult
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
    /**
     * 针对单候选入群的双向拉黑存在性检查：只绑定 chatId + userId，避免 IN 全量成员 ID。
     * 调用方需已在事务内锁定相关 Users / Chats 行。
     */
    private fun hasBlockedParticipant(chatId: String, userId: String): Boolean {
        val blockedByJoiner = exists(
            ChatParticipants.select(ChatParticipants.userId)
                .where {
                    (ChatParticipants.chatId eq chatId) and
                        (ChatParticipants.userId neq userId) and
                        (ChatParticipants.userId eq BlockedUsers.blockedId)
                },
        )
        val blockedJoiner = exists(
            ChatParticipants.select(ChatParticipants.userId)
                .where {
                    (ChatParticipants.chatId eq chatId) and
                        (ChatParticipants.userId neq userId) and
                        (ChatParticipants.userId eq BlockedUsers.blockerId)
                },
        )
        return BlockedUsers.select(BlockedUsers.blockerId)
            .where {
                ((BlockedUsers.blockerId eq userId) and blockedByJoiner) or
                    ((BlockedUsers.blockedId eq userId) and blockedJoiner)
            }
            .limit(1)
            .any()
    }


    /**
     * 读取频道的 `@username`（频道联邦 actor 的路径段）。
     *
     * 只读、不加锁：调用方（频道侧联邦关注入口）需要的只是一个稳定标识，
     * 并发改名最坏情况是拿到旧值——对端会把 Follow 发给旧 actor，可重试，不会造成一致性问题。
     *
     * @return `null` 表示该 id 不是 CHANNEL、或频道尚未设置 username。
     */
    suspend fun findChannelUsername(chatId: String): String? = serverTransaction {
        Chats.select(Chats.channelUsername)
            .where { (Chats.id eq chatId) and (Chats.chatType eq ChatType.CHANNEL) }
            .limit(1)
            .firstOrNull()
            ?.get(Chats.channelUsername)
            ?.let(::normalizeChannelUsername)
    }

    /** 仅查询公开元数据，不触碰 lastMessage / participants / groupInviteToken。 */
    suspend fun findPublicChannel(username: String): PublicChannelMetadata? {
        val normalized = normalizeChannelUsername(username) ?: return null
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
        val normalized = normalizeChannelUsername(username) ?: return null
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

            if (hasBlockedParticipant(chatId, userId)) {
                return@serverTransaction ChannelJoinResult(chatId = chatId, newlyJoined = false, blocked = true)
            }
            val effectiveLimit = effectiveGroupMemberLimit(chat, maxSubscribers)
            val subscriberCount = ChatParticipants.select(ChatParticipants.userId)
                .where { ChatParticipants.chatId eq chatId }
                .count()
            if (subscriberCount >= effectiveLimit.toLong()) {
                return@serverTransaction ChannelJoinResult(chatId = chatId, newlyJoined = false, limitExceeded = true)
            }

            val memberIds = ChatParticipants.select(ChatParticipants.userId)
                .where { ChatParticipants.chatId eq chatId }
                .map { it[ChatParticipants.userId] }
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
            recordConversationSyncEventInTx(
                isGroup = true,
                conversationId = chatId,
                payloadRef = UserEventPayloadRef.MEMBERSHIP_CHANGED,
                nowMs = now,
            )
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
            val normalized = normalizeChannelUsername(username)
            val currentNormalized = normalizeChannelUsername(chat[Chats.channelUsername])
            if (currentNormalized == normalized) {
                return@serverTransaction ChannelUsernameUpdateResult.Updated(
                    username = chat[Chats.channelUsername],
                    changed = false,
                )
            }
            if (normalized != null) {
                val conflict = Chats.select(Chats.id)
                    .where { (Chats.channelUsername eq normalized) and (Chats.id neq chatId) }
                    .limit(1)
                    .any()
                if (conflict) return@serverTransaction ChannelUsernameUpdateResult.Taken
            }
            val nextRevision = chat[Chats.memberRevision] + 1
            Chats.update({ Chats.id eq chatId }) {
                it[channelUsername] = normalized
                it[memberRevision] = nextRevision
            }
            GroupMutationTransaction.insertAudit(chatId, actorId, "CHANNEL_USERNAME_UPDATED")
            recordConversationSyncEventInTx(
                isGroup = true,
                conversationId = chatId,
                payloadRef = UserEventPayloadRef.METADATA_CHANGED,
            )
            ChannelUsernameUpdateResult.Updated(username = normalized, changed = true)
        }
    } catch (conflict: ExposedSQLException) {
        if (isUniqueViolation(conflict)) ChannelUsernameUpdateResult.Taken else throw conflict
    }
}
