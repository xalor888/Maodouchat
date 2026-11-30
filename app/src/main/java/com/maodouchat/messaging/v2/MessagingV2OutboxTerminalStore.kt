package com.maodouchat.messaging.v2

import androidx.room.withTransaction
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.domain.messaging.OutboxTerminalPort

/**
 * 发件箱放弃终态的落库实现：删 outbox 行与把消息置 FAILED 在**同一个事务**里，
 * 照 [MessagingV2MessageGateway.cancel] 的写法。
 *
 * 幂等：并发下 outbox 行已被别的路径处理（`discardOutbox` 返回 0）时不改消息状态，
 * 直接返回 `false`——放弃路径不该因为「别人先做了」而崩。
 */
internal class MessagingV2OutboxTerminalStore(
    private val database: AppDatabase,
) : OutboxTerminalPort {
    override suspend fun failTerminal(
        messageId: String,
        ownerUserId: String,
        expectedState: String,
    ): Boolean = database.withTransaction {
        val discarded = database.messagingV2Dao()
            .discardOutbox(messageId, ownerUserId, expectedState)
        if (discarded == 0) return@withTransaction false
        database.messageDao().updateMessageStatus(messageId, MessageStatus.FAILED.name)
        true
    }
}
