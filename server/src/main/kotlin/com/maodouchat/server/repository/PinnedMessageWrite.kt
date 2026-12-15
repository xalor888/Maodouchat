package com.maodouchat.server.repository

import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.PinnedMessages
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.messaging.v2.MessagingV2RecordClass
import com.maodouchat.server.service.isUniqueViolation
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll

// 置顶消息变更（置顶/取消/清空）。

/**
 * @param actorIsManager 群聊时由路由传入 isOwnerOrAdmin；单聊恒 true
 */
suspend fun PinnedMessageRepository.toggle(
    chatId: String,
    messageId: String,
    actorId: String,
    actorIsManager: Boolean,
    requireBotDeliverable: Boolean = false
): ToggleOutcome {
    // PG：唯一冲突后当前事务 abort，同事务任何后续查询都抛 25P02（500）；
    // 且嵌套事务复用外层连接救不回来——必须 catch 在事务外、回滚后开新事务回读。
    return try {
        serverTransaction {
            if (requireBotDeliverable && !BotRepository.isBotDeliverableInTx(actorId, System.currentTimeMillis())) {
                return@serverTransaction ToggleOutcome(PinResult.FORBIDDEN)
            }
            val chat = Chats.selectAll().where { Chats.id eq chatId }.firstOrNull()
                ?: return@serverTransaction ToggleOutcome(PinResult.NOT_FOUND)
            val isGroup = chat[Chats.isGroup]
            if (isGroup && !actorIsManager) {
                return@serverTransaction ToggleOutcome(PinResult.FORBIDDEN)
            }
            val isMember = ChatParticipants.selectAll()
                .where { (ChatParticipants.chatId eq chatId) and (ChatParticipants.userId eq actorId) }
                .firstOrNull() != null
            if (!isMember) return@serverTransaction ToggleOutcome(PinResult.FORBIDDEN)

            val msg = MessagingV2Messages.selectAll()
                .where { MessagingV2Messages.id eq messageId }
                .firstOrNull()
                ?: return@serverTransaction ToggleOutcome(PinResult.NOT_FOUND)
            if (msg[MessagingV2Messages.conversationId] != chatId) {
                return@serverTransaction ToggleOutcome(PinResult.NOT_FOUND)
            }
            if (msg[MessagingV2Messages.recordClass] != MessagingV2RecordClass.MESSAGE) {
                // 允许取消历史脏数据
                val existingDirty = PinnedMessages.selectAll()
                    .where { (PinnedMessages.chatId eq chatId) and (PinnedMessages.messageId eq messageId) }
                    .firstOrNull()
                if (existingDirty != null) {
                    PinnedMessages.deleteWhere {
                        (PinnedMessages.chatId eq chatId) and (PinnedMessages.messageId eq messageId)
                    }
                    return@serverTransaction ToggleOutcome(PinResult.UNPINNED, listInTx(chatId))
                }
                return@serverTransaction ToggleOutcome(PinResult.NOT_PINNABLE)
            }

            val existing = PinnedMessages.selectAll()
                .where { (PinnedMessages.chatId eq chatId) and (PinnedMessages.messageId eq messageId) }
                .forUpdate()
                .firstOrNull()
            if (existing != null) {
                PinnedMessages.deleteWhere {
                    (PinnedMessages.chatId eq chatId) and (PinnedMessages.messageId eq messageId)
                }
                return@serverTransaction ToggleOutcome(PinResult.UNPINNED, listInTx(chatId))
            }

            val count = PinnedMessages.selectAll()
                .where { PinnedMessages.chatId eq chatId }
                .forUpdate()
                .toList()
                .size
            if (count >= PinnedMessageRepository.MAX_PINS_PER_CHAT) {
                return@serverTransaction ToggleOutcome(PinResult.LIMIT, listInTx(chatId))
            }

            // 并发 toggle 竞态：两条 unpinned→pin 同时进入，forUpdate 对不存在的行无效，
            // 后到者会因 (chatId, messageId) 唯一约束抛异常；由外层 catch 在回滚后的新事务回读。
            PinnedMessages.insert {
                it[PinnedMessages.chatId] = chatId
                it[PinnedMessages.messageId] = messageId
                it[PinnedMessages.pinnedBy] = actorId
                it[PinnedMessages.pinnedAt] = System.currentTimeMillis()
            }
            ToggleOutcome(PinResult.PINNED, listInTx(chatId))
        }
    } catch (e: Exception) {
        if (isUniqueViolation(e)) {
            // 本事务已由 Exposed 回滚并归还连接；新事务读取胜者已提交的置顶列表
            serverTransaction { ToggleOutcome(PinResult.PINNED, listInTx(chatId)) }
        } else throw e
    }
}

suspend fun PinnedMessageRepository.unpin(
    chatId: String,
    messageId: String,
    actorId: String,
    actorIsManager: Boolean,
    requireBotDeliverable: Boolean = false,
): UnpinOutcome = serverTransaction {
    if (requireBotDeliverable && !BotRepository.isBotDeliverableInTx(actorId, System.currentTimeMillis())) {
        return@serverTransaction UnpinOutcome(PinResult.FORBIDDEN)
    }
    val chat = Chats.selectAll().where { Chats.id eq chatId }.firstOrNull()
        ?: return@serverTransaction UnpinOutcome(PinResult.NOT_FOUND)
    if (chat[Chats.isGroup] && !actorIsManager) {
        return@serverTransaction UnpinOutcome(PinResult.FORBIDDEN)
    }
    val isMember = ChatParticipants.selectAll()
        .where { (ChatParticipants.chatId eq chatId) and (ChatParticipants.userId eq actorId) }
        .firstOrNull() != null
    if (!isMember) return@serverTransaction UnpinOutcome(PinResult.FORBIDDEN)

    val removed = PinnedMessages.deleteWhere {
        (PinnedMessages.chatId eq chatId) and (PinnedMessages.messageId eq messageId)
    }
    UnpinOutcome(
        result = PinResult.UNPINNED,
        pins = listInTx(chatId),
        alreadyUnpinned = removed == 0,
    )
}


/**
 * Clear all pins for a chat (bot/admin). Returns remaining list (empty on success).
 */
suspend fun PinnedMessageRepository.clearAll(
    chatId: String,
    actorId: String,
    actorIsManager: Boolean,
    requireBotDeliverable: Boolean = false
): ToggleOutcome {
    return serverTransaction {
        if (requireBotDeliverable && !BotRepository.isBotDeliverableInTx(actorId, System.currentTimeMillis())) {
            return@serverTransaction ToggleOutcome(PinResult.FORBIDDEN)
        }
        val chat = Chats.selectAll().where { Chats.id eq chatId }.firstOrNull()
            ?: return@serverTransaction ToggleOutcome(PinResult.NOT_FOUND)
        val isGroup = chat[Chats.isGroup]
        if (isGroup && !actorIsManager) {
            return@serverTransaction ToggleOutcome(PinResult.FORBIDDEN)
        }
        val isMember = ChatParticipants.selectAll()
            .where { (ChatParticipants.chatId eq chatId) and (ChatParticipants.userId eq actorId) }
            .firstOrNull() != null
        if (!isMember) return@serverTransaction ToggleOutcome(PinResult.FORBIDDEN)
        PinnedMessages.deleteWhere { PinnedMessages.chatId eq chatId }
        ToggleOutcome(PinResult.UNPINNED, emptyList())
    }
}
