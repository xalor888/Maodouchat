package com.maodouchat.server.repository

import com.maodouchat.server.db.PinnedMessages
import com.maodouchat.server.model.PinnedMessageResponse
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.selectAll
import kotlinx.coroutines.Dispatchers
import org.jetbrains.exposed.sql.transactions.experimental.newSuspendedTransaction

// 置顶消息查询。

suspend fun PinnedMessageRepository.list(chatId: String): List<PinnedMessageResponse> {
    return newSuspendedTransaction(Dispatchers.IO) {
        listInTx(chatId)
    }
}


internal fun PinnedMessageRepository.listInTx(chatId: String): List<PinnedMessageResponse> {
    return PinnedMessages.selectAll()
        .where { PinnedMessages.chatId eq chatId }
        .orderBy(PinnedMessages.pinnedAt to SortOrder.DESC)
        .map { row ->
            PinnedMessageResponse(
                chatId = row[PinnedMessages.chatId],
                messageId = row[PinnedMessages.messageId],
                pinnedBy = row[PinnedMessages.pinnedBy],
                pinnedAt = row[PinnedMessages.pinnedAt]
            )
        }
}
