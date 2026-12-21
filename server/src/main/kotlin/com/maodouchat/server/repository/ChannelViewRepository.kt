package com.maodouchat.server.repository

import com.maodouchat.server.db.ChannelMessageViews
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.model.ChatType
import com.maodouchat.server.messaging.v2.MessagingV2RecordClass
import com.maodouchat.server.service.isUniqueViolation
import org.jetbrains.exposed.exceptions.ExposedSQLException
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert

sealed interface ChannelViewResult {
    data class Ok(val count: Long) : ChannelViewResult
    data object ChannelNotFound : ChannelViewResult
    data object NotMember : ChannelViewResult
    data object MessageNotFound : ChannelViewResult
}

/** 频道消息去重阅读数（P1-5）：按 (chat_id, message_id, viewer_id) 复合主键幂等记录。 */
class ChannelViewRepository {

    /**
     * 校验频道与成员身份、再校验消息归属，最后幂等写入阅读记录并返回最新去重阅读数。
     * 校验顺序故意先判成员再判消息存在性，避免非成员枚举私有频道内的 messageId。
     */
    suspend fun recordView(
        chatId: String,
        messageId: String,
        viewerId: String,
    ): ChannelViewResult = try {
        serverTransaction {
            val accessFailure = validateAccessInTx(chatId, messageId, viewerId)
            if (accessFailure != null) return@serverTransaction accessFailure

            val alreadyViewed = ChannelMessageViews.select(ChannelMessageViews.viewerId)
                .where {
                    (ChannelMessageViews.chatId eq chatId) and
                        (ChannelMessageViews.messageId eq messageId) and
                        (ChannelMessageViews.viewerId eq viewerId)
                }
                .limit(1)
                .any()
            if (!alreadyViewed) {
                ChannelMessageViews.insert {
                    it[ChannelMessageViews.chatId] = chatId
                    it[ChannelMessageViews.messageId] = messageId
                    it[ChannelMessageViews.viewerId] = viewerId
                    it[ChannelMessageViews.viewedAt] = System.currentTimeMillis()
                }
            }
            ChannelViewResult.Ok(countViewsInTx(chatId, messageId))
        }
    } catch (conflict: ExposedSQLException) {
        // PG：唯一冲突会 abort 当前事务，必须在事务外捕获后开新事务回读最新计数。
        if (!isUniqueViolation(conflict)) throw conflict
        serverTransaction {
            val accessFailure = validateAccessInTx(chatId, messageId, viewerId)
            if (accessFailure != null) return@serverTransaction accessFailure
            ChannelViewResult.Ok(countViewsInTx(chatId, messageId))
        }
    }

    /** 读取指定频道消息的去重阅读数；仅该频道成员可读。 */
    suspend fun viewCount(
        chatId: String,
        messageId: String,
        viewerId: String,
    ): ChannelViewResult = serverTransaction {
        val accessFailure = validateAccessInTx(chatId, messageId, viewerId)
        if (accessFailure != null) return@serverTransaction accessFailure
        ChannelViewResult.Ok(countViewsInTx(chatId, messageId))
    }

    private fun validateAccessInTx(
        chatId: String,
        messageId: String,
        viewerId: String,
    ): ChannelViewResult? {
        val chat = Chats.select(Chats.id, Chats.chatType)
            .where { Chats.id eq chatId }
            .limit(1)
            .firstOrNull()
        if (chat == null || chat[Chats.chatType] != ChatType.CHANNEL) {
            return ChannelViewResult.ChannelNotFound
        }
        val isMember = ChatParticipants.select(ChatParticipants.userId)
            .where { (ChatParticipants.chatId eq chatId) and (ChatParticipants.userId eq viewerId) }
            .limit(1)
            .any()
        if (!isMember) return ChannelViewResult.NotMember

        val messageExists = MessagingV2Messages.select(MessagingV2Messages.id)
            .where {
                (MessagingV2Messages.id eq messageId) and
                    (MessagingV2Messages.conversationId eq chatId) and
                    (MessagingV2Messages.recordClass eq MessagingV2RecordClass.MESSAGE)
            }
            .limit(1)
            .any()
        if (!messageExists) return ChannelViewResult.MessageNotFound
        return null
    }

    private fun countViewsInTx(chatId: String, messageId: String): Long =
        ChannelMessageViews.select(ChannelMessageViews.viewerId)
            .where {
                (ChannelMessageViews.chatId eq chatId) and
                    (ChannelMessageViews.messageId eq messageId)
            }
            .count()
}
