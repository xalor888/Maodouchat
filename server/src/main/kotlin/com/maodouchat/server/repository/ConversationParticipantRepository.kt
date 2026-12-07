package com.maodouchat.server.repository

import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.Users
import com.maodouchat.server.model.ChatType
import com.maodouchat.server.model.GroupMemberResponse
import kotlinx.coroutines.Dispatchers
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.select
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.experimental.newSuspendedTransaction

/**
 * Read-only participant, role and membership snapshot boundary.
 *
 * 每个公开入口都是 `suspend` + [newSuspendedTransaction]（`Dispatchers.IO`）：这些方法几乎
 * 每个 bot/群管理路由都要在落库前调用一次（`isParticipant` 单方法就有 116 个调用点），
 * 阻塞式事务会把 SQL 压在 Ktor handler 所在的 Netty 事件循环线程上。事务体内联的
 * `*InTx` 变体保持包内可见，供已经在事务里的调用方复用，避免嵌套开事务。
 */
class ConversationParticipantRepository {
    suspend fun participantIds(chatId: String): List<String> =
        newSuspendedTransaction(Dispatchers.IO) { participantIdsInTx(chatId) }

    /** 供已持有事务的调用方复用（如 `GroupMembershipReads` / `GroupMembershipService`）。 */
    internal fun participantIdsInTx(chatId: String): List<String> =
        ChatParticipants.select(ChatParticipants.userId)
            .where { ChatParticipants.chatId eq chatId }
            .map { it[ChatParticipants.userId] }

    /** 某用户参与的会话 ID 列表（B12：Bot 路由获取 bot 所在群，替代 route 内事务）。 */
    suspend fun chatIdsForUser(userId: String): List<String> =
        newSuspendedTransaction(Dispatchers.IO) { chatIdsForUserInTx(userId) }

    private fun chatIdsForUserInTx(userId: String): List<String> =
        ChatParticipants.select(ChatParticipants.chatId)
            .where { ChatParticipants.userId eq userId }
            .map { it[ChatParticipants.chatId] }
            .distinct()

    suspend fun groupRevisionAndParticipantIds(chatIds: List<String>): Map<String, Pair<Long, List<String>>> =
        newSuspendedTransaction(Dispatchers.IO) { groupRevisionAndParticipantIdsInTx(chatIds) }

    private fun groupRevisionAndParticipantIdsInTx(
        chatIds: List<String>,
    ): Map<String, Pair<Long, List<String>>> {
        if (chatIds.isEmpty()) return emptyMap()
        val revisions = Chats.select(Chats.id, Chats.memberRevision)
            .where { (Chats.id inList chatIds.distinct()) and (Chats.isGroup eq true) }
            .associate { it[Chats.id] to it[Chats.memberRevision] }
        if (revisions.isEmpty()) return emptyMap()
        val participants = ChatParticipants.selectAll()
            .where { ChatParticipants.chatId inList revisions.keys }
            .groupBy { it[ChatParticipants.chatId] }
            .mapValues { (_, rows) -> rows.map { it[ChatParticipants.userId] } }
        return revisions.mapValues { (chatId, revision) -> revision to participants[chatId].orEmpty() }
    }

    suspend fun isParticipant(chatId: String, userId: String): Boolean =
        newSuspendedTransaction(Dispatchers.IO) { isParticipantInTx(chatId, userId) }

    private fun isParticipantInTx(chatId: String, userId: String): Boolean =
        ChatParticipants.select(ChatParticipants.userId)
            .where {
                (ChatParticipants.chatId eq chatId) and
                    (ChatParticipants.userId eq userId)
            }
            .limit(1)
            .any()

    suspend fun chatType(chatId: String): String? =
        newSuspendedTransaction(Dispatchers.IO) { chatTypeInTx(chatId) }

    private fun chatTypeInTx(chatId: String): String? =
        Chats.select(Chats.chatType)
            .where { Chats.id eq chatId }
            .firstOrNull()
            ?.get(Chats.chatType)

    suspend fun isChannelOwner(chatId: String, userId: String): Boolean =
        newSuspendedTransaction(Dispatchers.IO) { isChannelOwnerInTx(chatId, userId) }

    private fun isChannelOwnerInTx(chatId: String, userId: String): Boolean {
        return chatTypeInTx(chatId) == ChatType.CHANNEL && memberRoleInTx(chatId, userId) == ROLE_OWNER
    }

    suspend fun groupMembershipSnapshotForDeletion(userId: String): List<Pair<String, List<String>>> =
        newSuspendedTransaction(Dispatchers.IO) { groupMembershipSnapshotForDeletionInTx(userId) }

    private fun groupMembershipSnapshotForDeletionInTx(userId: String): List<Pair<String, List<String>>> {
        val memberChatIds = ChatParticipants.select(ChatParticipants.chatId)
            .where { ChatParticipants.userId eq userId }
            .map { it[ChatParticipants.chatId] }
            .distinct()
        if (memberChatIds.isEmpty()) return emptyList()
        val groupIds = Chats.select(Chats.id)
            .where { (Chats.id inList memberChatIds) and (Chats.isGroup eq true) }
            .mapTo(linkedSetOf()) { it[Chats.id] }
        if (groupIds.isEmpty()) return emptyList()
        return ChatParticipants.selectAll()
            .where { ChatParticipants.chatId inList groupIds }
            .groupBy { it[ChatParticipants.chatId] }
            .map { (chatId, rows) -> chatId to rows.map { it[ChatParticipants.userId] } }
    }

    suspend fun memberRole(chatId: String, userId: String): String? =
        newSuspendedTransaction(Dispatchers.IO) { memberRoleInTx(chatId, userId) }

    suspend fun isOwnerOrAdmin(chatId: String, userId: String): Boolean =
        newSuspendedTransaction(Dispatchers.IO) { isOwnerOrAdminInTx(chatId, userId) }

    private fun isOwnerOrAdminInTx(chatId: String, userId: String): Boolean =
        memberRoleInTx(chatId, userId) in ADMIN_ROLES

    suspend fun groupMembers(chatId: String, viewerId: String? = null): List<GroupMemberResponse> =
        newSuspendedTransaction(Dispatchers.IO) { groupMembersInTx(chatId, viewerId) }

    private fun groupMembersInTx(chatId: String, viewerId: String? = null): List<GroupMemberResponse> {
        val blocked = ConversationVisibility.blockedUserIdsInTx(viewerId)
        return (ChatParticipants innerJoin Users)
            .selectAll()
            .where { ChatParticipants.chatId eq chatId }
            .filter { it[Users.deletedAt] == null }
            .filterNot { it[Users.id] in blocked }
            .map {
                GroupMemberResponse(
                    userId = it[Users.id],
                    name = it[Users.name],
                    avatar = it[Users.avatar],
                    role = it[ChatParticipants.role],
                    title = it[ChatParticipants.title],
                    groupNickname = it[ChatParticipants.groupNickname],
                    joinedAt = it[ChatParticipants.joinedAt],
                    isOnline = it[Users.showOnline] && it[Users.isOnline],
                    mutedUntil = it[ChatParticipants.mutedUntil],
                )
            }
            .sortedWith(compareBy({ roleOrder(it.role) }, GroupMemberResponse::joinedAt))
    }

    suspend fun mutedUntil(chatId: String, userId: String): Long =
        newSuspendedTransaction(Dispatchers.IO) { mutedUntilInTx(chatId, userId) }

    private fun mutedUntilInTx(chatId: String, userId: String): Long =
        ChatParticipants.select(ChatParticipants.mutedUntil)
            .where {
                (ChatParticipants.chatId eq chatId) and
                    (ChatParticipants.userId eq userId)
            }
            .firstOrNull()
            ?.get(ChatParticipants.mutedUntil)
            ?: 0L

    suspend fun isMuted(chatId: String, userId: String, now: Long = System.currentTimeMillis()): Boolean =
        newSuspendedTransaction(Dispatchers.IO) { isMutedInTx(chatId, userId, now) }

    private fun isMutedInTx(
        chatId: String,
        userId: String,
        now: Long = System.currentTimeMillis(),
    ): Boolean {
        val member = ChatParticipants.select(ChatParticipants.role, ChatParticipants.mutedUntil)
            .where {
                (ChatParticipants.chatId eq chatId) and
                    (ChatParticipants.userId eq userId)
            }
            .firstOrNull()
            ?: return false
        return member[ChatParticipants.role] != ROLE_OWNER && member[ChatParticipants.mutedUntil] > now
    }

    private fun memberRoleInTx(chatId: String, userId: String): String? =
        ChatParticipants.select(ChatParticipants.role)
            .where {
                (ChatParticipants.chatId eq chatId) and
                    (ChatParticipants.userId eq userId)
            }
            .firstOrNull()
            ?.get(ChatParticipants.role)

    private fun roleOrder(role: String): Int = when (role) {
        ROLE_OWNER -> 0
        ROLE_ADMIN -> 1
        else -> 2
    }

    private companion object {
        const val ROLE_OWNER = "OWNER"
        const val ROLE_ADMIN = "ADMIN"
        val ADMIN_ROLES = setOf(ROLE_OWNER, ROLE_ADMIN)
    }
}
