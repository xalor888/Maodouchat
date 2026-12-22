package com.maodouchat.server.repository

import com.maodouchat.server.db.ChannelDiscussionLinks
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.model.ChatType
import com.maodouchat.server.service.isUniqueViolation
import org.jetbrains.exposed.exceptions.ExposedSQLException
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.update

sealed interface ChannelDiscussionBindResult {
    data class Bound(val channelId: String, val groupId: String) : ChannelDiscussionBindResult
    data object ChannelNotFound : ChannelDiscussionBindResult
    data object NotAChannel : ChannelDiscussionBindResult
    data object ChannelOwnerRequired : ChannelDiscussionBindResult
    data object GroupNotFound : ChannelDiscussionBindResult
    data object InvalidDiscussionGroup : ChannelDiscussionBindResult
    data object GroupAdminRequired : ChannelDiscussionBindResult
}

sealed interface ChannelDiscussionGetResult {
    data class Binding(val channelId: String, val groupId: String?) : ChannelDiscussionGetResult {
        val bound: Boolean get() = groupId != null
    }
    data object ChannelNotFound : ChannelDiscussionGetResult
    data object NotAChannel : ChannelDiscussionGetResult
    data object NotChannelMember : ChannelDiscussionGetResult
}

sealed interface ChannelDiscussionUnbindResult {
    data class Unbound(val unbound: Boolean) : ChannelDiscussionUnbindResult
    data object ChannelNotFound : ChannelDiscussionUnbindResult
    data object NotAChannel : ChannelDiscussionUnbindResult
    data object ChannelOwnerRequired : ChannelDiscussionUnbindResult
}

/** 频道讨论群绑定关系仓储（仅第一步：绑定/查询/解绑，不含帖子镜像与评论 API）。 */
class ChannelDiscussionRepository {

    suspend fun bind(
        channelId: String,
        groupId: String,
        actorId: String,
        now: Long = System.currentTimeMillis(),
    ): ChannelDiscussionBindResult = try {
        serverTransaction {
            val validationError = validateBindInTx(channelId, groupId, actorId)
            if (validationError != null) return@serverTransaction validationError

            val updated = ChannelDiscussionLinks.update({ ChannelDiscussionLinks.channelId eq channelId }) {
                it[ChannelDiscussionLinks.groupId] = groupId
                it[ChannelDiscussionLinks.boundBy] = actorId
                it[ChannelDiscussionLinks.boundAt] = now
            }
            if (updated == 0) {
                ChannelDiscussionLinks.insert {
                    it[ChannelDiscussionLinks.channelId] = channelId
                    it[ChannelDiscussionLinks.groupId] = groupId
                    it[ChannelDiscussionLinks.boundBy] = actorId
                    it[ChannelDiscussionLinks.boundAt] = now
                }
            }
            ChannelDiscussionBindResult.Bound(channelId = channelId, groupId = groupId)
        }
    } catch (conflict: ExposedSQLException) {
        // PG：唯一冲突会 abort 当前事务，必须在事务外捕获后开新事务重校验并覆盖更新。
        if (!isUniqueViolation(conflict)) throw conflict
        serverTransaction {
            val validationError = validateBindInTx(channelId, groupId, actorId)
            if (validationError != null) return@serverTransaction validationError

            ChannelDiscussionLinks.update({ ChannelDiscussionLinks.channelId eq channelId }) {
                it[ChannelDiscussionLinks.groupId] = groupId
                it[ChannelDiscussionLinks.boundBy] = actorId
                it[ChannelDiscussionLinks.boundAt] = now
            }
            ChannelDiscussionBindResult.Bound(channelId = channelId, groupId = groupId)
        }
    }

    suspend fun get(
        channelId: String,
        actorId: String,
    ): ChannelDiscussionGetResult = serverTransaction {
        val channelType = chatTypeInTx(channelId) ?: return@serverTransaction ChannelDiscussionGetResult.ChannelNotFound
        if (channelType != ChatType.CHANNEL) return@serverTransaction ChannelDiscussionGetResult.NotAChannel
        if (!isParticipantInTx(channelId, actorId)) return@serverTransaction ChannelDiscussionGetResult.NotChannelMember

        val groupId = ChannelDiscussionLinks.select(ChannelDiscussionLinks.groupId)
            .where { ChannelDiscussionLinks.channelId eq channelId }
            .limit(1)
            .firstOrNull()
            ?.get(ChannelDiscussionLinks.groupId)
        ChannelDiscussionGetResult.Binding(channelId = channelId, groupId = groupId)
    }

    suspend fun unbind(
        channelId: String,
        actorId: String,
    ): ChannelDiscussionUnbindResult = serverTransaction {
        val channelType = chatTypeInTx(channelId) ?: return@serverTransaction ChannelDiscussionUnbindResult.ChannelNotFound
        if (channelType != ChatType.CHANNEL) return@serverTransaction ChannelDiscussionUnbindResult.NotAChannel
        if (memberRoleInTx(channelId, actorId) != ROLE_OWNER) {
            return@serverTransaction ChannelDiscussionUnbindResult.ChannelOwnerRequired
        }

        val deleted = ChannelDiscussionLinks.deleteWhere { ChannelDiscussionLinks.channelId eq channelId }
        ChannelDiscussionUnbindResult.Unbound(unbound = deleted > 0)
    }

    private fun validateBindInTx(
        channelId: String,
        groupId: String,
        actorId: String,
    ): ChannelDiscussionBindResult? {
        val channelType = chatTypeInTx(channelId) ?: return ChannelDiscussionBindResult.ChannelNotFound
        if (channelType != ChatType.CHANNEL) return ChannelDiscussionBindResult.NotAChannel
        if (memberRoleInTx(channelId, actorId) != ROLE_OWNER) return ChannelDiscussionBindResult.ChannelOwnerRequired

        val groupRow = Chats.select(Chats.id, Chats.isGroup, Chats.chatType)
            .where { Chats.id eq groupId }
            .limit(1)
            .firstOrNull()
            ?: return ChannelDiscussionBindResult.GroupNotFound
        if (!groupRow[Chats.isGroup] || groupRow[Chats.chatType] != ChatType.GROUP) {
            return ChannelDiscussionBindResult.InvalidDiscussionGroup
        }
        if (memberRoleInTx(groupId, actorId) !in GROUP_ADMIN_ROLES) {
            return ChannelDiscussionBindResult.GroupAdminRequired
        }
        return null
    }

    private fun chatTypeInTx(chatId: String): String? =
        Chats.select(Chats.chatType)
            .where { Chats.id eq chatId }
            .limit(1)
            .firstOrNull()
            ?.get(Chats.chatType)

    private fun isParticipantInTx(chatId: String, userId: String): Boolean =
        ChatParticipants.select(ChatParticipants.userId)
            .where {
                (ChatParticipants.chatId eq chatId) and
                    (ChatParticipants.userId eq userId)
            }
            .limit(1)
            .any()

    private fun memberRoleInTx(chatId: String, userId: String): String? =
        ChatParticipants.select(ChatParticipants.role)
            .where {
                (ChatParticipants.chatId eq chatId) and
                    (ChatParticipants.userId eq userId)
            }
            .limit(1)
            .firstOrNull()
            ?.get(ChatParticipants.role)

    private companion object {
        const val ROLE_OWNER = "OWNER"
        const val ROLE_ADMIN = "ADMIN"
        val GROUP_ADMIN_ROLES = setOf(ROLE_OWNER, ROLE_ADMIN)
    }
}
