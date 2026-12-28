package com.maodouchat.server.repository

import com.maodouchat.server.db.ChannelPublisherSettingsTable
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.model.ChatType
import com.maodouchat.server.service.isUniqueViolation
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.exceptions.ExposedSQLException
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update

@Serializable
data class ChannelPublisherSettingsResponse(
    val channelId: String,
    val signMessages: Boolean,
    val includeCustomTitle: Boolean,
    val version: Long,
    val updatedAt: Long,
)

sealed interface ChannelPublisherSettingsGetResult {
    data class Ok(val settings: ChannelPublisherSettingsResponse) : ChannelPublisherSettingsGetResult
    data object ChannelNotFound : ChannelPublisherSettingsGetResult
    data object NotMember : ChannelPublisherSettingsGetResult
    data object NotAChannel : ChannelPublisherSettingsGetResult
}

sealed interface ChannelPublisherSettingsUpdateResult {
    data class Ok(val settings: ChannelPublisherSettingsResponse) : ChannelPublisherSettingsUpdateResult
    data class Conflict(val current: ChannelPublisherSettingsResponse) : ChannelPublisherSettingsUpdateResult
    data object ChannelNotFound : ChannelPublisherSettingsUpdateResult
    data object NotMember : ChannelPublisherSettingsUpdateResult
    data object NotAChannel : ChannelPublisherSettingsUpdateResult
    data object PublisherRoleRequired : ChannelPublisherSettingsUpdateResult
}

/** Per-user, per-channel publisher signature settings with optimistic concurrency and user-scoped sync events. */
class ChannelPublisherSettingsRepository {

    suspend fun get(
        channelId: String,
        userId: String,
    ): ChannelPublisherSettingsGetResult = serverTransaction {
        val chat = Chats.select(Chats.id, Chats.chatType)
            .where { Chats.id eq channelId }
            .limit(1)
            .firstOrNull()
            ?: return@serverTransaction ChannelPublisherSettingsGetResult.ChannelNotFound
        val isMember = ChatParticipants.select(ChatParticipants.userId)
            .where { (ChatParticipants.chatId eq channelId) and (ChatParticipants.userId eq userId) }
            .limit(1)
            .any()
        if (!isMember) return@serverTransaction ChannelPublisherSettingsGetResult.NotMember
        if (chat[Chats.chatType] != ChatType.CHANNEL) {
            return@serverTransaction ChannelPublisherSettingsGetResult.NotAChannel
        }
        val stored = loadSettingsRowInTx(channelId, userId, forUpdate = false)
        ChannelPublisherSettingsGetResult.Ok(stored?.toResponse(channelId) ?: defaultResponse(channelId))
    }

    suspend fun update(
        channelId: String,
        userId: String,
        signMessages: Boolean,
        includeCustomTitle: Boolean,
        expectedVersion: Long? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): ChannelPublisherSettingsUpdateResult {
        for (attempt in 0..1) {
            try {
                return serverTransaction {
                    updateInTx(
                        channelId = channelId,
                        userId = userId,
                        signMessages = signMessages,
                        includeCustomTitle = includeCustomTitle,
                        expectedVersion = expectedVersion,
                        nowMs = nowMs,
                    )
                }
            } catch (conflict: ExposedSQLException) {
                if (attempt == 0 && isUniqueViolation(conflict)) continue
                throw conflict
            }
        }
        error("channel publisher settings update exhausted retry")
    }

    private fun updateInTx(
        channelId: String,
        userId: String,
        signMessages: Boolean,
        includeCustomTitle: Boolean,
        expectedVersion: Long?,
        nowMs: Long,
    ): ChannelPublisherSettingsUpdateResult {
        val chat = Chats.select(Chats.id, Chats.chatType)
            .where { Chats.id eq channelId }
            .limit(1)
            .firstOrNull()
            ?: return ChannelPublisherSettingsUpdateResult.ChannelNotFound
        val participant = ChatParticipants.select(ChatParticipants.role)
            .where { (ChatParticipants.chatId eq channelId) and (ChatParticipants.userId eq userId) }
            .limit(1)
            .forUpdate()
            .firstOrNull()
            ?: return ChannelPublisherSettingsUpdateResult.NotMember
        if (chat[Chats.chatType] != ChatType.CHANNEL) {
            return ChannelPublisherSettingsUpdateResult.NotAChannel
        }
        val role = participant[ChatParticipants.role].trim().uppercase()
        if (role !in PUBLISHER_ROLES) {
            return ChannelPublisherSettingsUpdateResult.PublisherRoleRequired
        }
        val stored = loadSettingsRowInTx(channelId, userId, forUpdate = true)
        val current = stored?.toResponse(channelId) ?: defaultResponse(channelId)
        if (expectedVersion != null && expectedVersion != current.version) {
            return ChannelPublisherSettingsUpdateResult.Conflict(current)
        }
        if (current.signMessages == signMessages && current.includeCustomTitle == includeCustomTitle) {
            return ChannelPublisherSettingsUpdateResult.Ok(current)
        }
        val nextVersion = current.version + 1L
        val nextUpdatedAt = maxOf(current.updatedAt, nowMs.coerceAtLeast(0L))
        if (stored == null) {
            ChannelPublisherSettingsTable.insert {
                it[ChannelPublisherSettingsTable.channelId] = channelId
                it[ChannelPublisherSettingsTable.userId] = userId
                it[ChannelPublisherSettingsTable.signMessages] = signMessages
                it[ChannelPublisherSettingsTable.includeCustomTitle] = includeCustomTitle
                it[ChannelPublisherSettingsTable.version] = nextVersion
                it[ChannelPublisherSettingsTable.updatedAt] = nextUpdatedAt
            }
        } else {
            ChannelPublisherSettingsTable.update({
                (ChannelPublisherSettingsTable.channelId eq channelId) and
                    (ChannelPublisherSettingsTable.userId eq userId)
            }) {
                it[ChannelPublisherSettingsTable.signMessages] = signMessages
                it[ChannelPublisherSettingsTable.includeCustomTitle] = includeCustomTitle
                it[ChannelPublisherSettingsTable.version] = nextVersion
                it[ChannelPublisherSettingsTable.updatedAt] = nextUpdatedAt
            }
        }
        insertUserEventInTx(
            userId = userId,
            kind = UserEventKind.CHANNEL_PUBLISHER_SETTINGS,
            conversationId = channelId,
            payloadRef = nextVersion.toString(),
            nowMs = nextUpdatedAt,
        )
        return ChannelPublisherSettingsUpdateResult.Ok(
            ChannelPublisherSettingsResponse(
                channelId = channelId,
                signMessages = signMessages,
                includeCustomTitle = includeCustomTitle,
                version = nextVersion,
                updatedAt = nextUpdatedAt,
            ),
        )
    }

    private fun loadSettingsRowInTx(
        channelId: String,
        userId: String,
        forUpdate: Boolean,
    ): ResultRow? {
        val query = ChannelPublisherSettingsTable.selectAll()
            .where {
                (ChannelPublisherSettingsTable.channelId eq channelId) and
                    (ChannelPublisherSettingsTable.userId eq userId)
            }
            .limit(1)
        return (if (forUpdate) query.forUpdate() else query).firstOrNull()
    }

    private fun ResultRow.toResponse(channelId: String): ChannelPublisherSettingsResponse =
        ChannelPublisherSettingsResponse(
            channelId = channelId,
            signMessages = this[ChannelPublisherSettingsTable.signMessages],
            includeCustomTitle = this[ChannelPublisherSettingsTable.includeCustomTitle],
            version = this[ChannelPublisherSettingsTable.version].coerceAtLeast(0L),
            updatedAt = this[ChannelPublisherSettingsTable.updatedAt].coerceAtLeast(0L),
        )

    private fun defaultResponse(channelId: String): ChannelPublisherSettingsResponse =
        ChannelPublisherSettingsResponse(
            channelId = channelId,
            signMessages = false,
            includeCustomTitle = true,
            version = 0L,
            updatedAt = 0L,
        )

    private companion object {
        val PUBLISHER_ROLES = setOf("OWNER", "ADMIN")
    }
}
