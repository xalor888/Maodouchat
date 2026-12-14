package com.maodouchat.data.local

import com.maodouchat.data.local.dao.PendingReadReceiptDao
import com.maodouchat.data.local.entity.PendingReadReceiptEntity
import com.maodouchat.domain.messaging.PendingReadReceipt
import com.maodouchat.domain.messaging.PendingReadReceiptStore

internal class RoomPendingReadReceiptStore(
    private val dao: PendingReadReceiptDao,
) : PendingReadReceiptStore {

    override suspend fun load(ownerUserId: String, chatId: String): PendingReadReceipt? =
        dao.get(ownerUserId, chatId)?.let { entity ->
            PendingReadReceipt(
                ownerUserId = entity.ownerUserId,
                chatId = entity.chatId,
                watermarkMessageId = entity.watermarkMessageId,
                watermarkTimestamp = entity.watermarkTimestamp,
                groupRevision = entity.groupRevision,
            )
        }

    override suspend fun save(receipt: PendingReadReceipt) {
        dao.upsert(
            PendingReadReceiptEntity(
                ownerUserId = receipt.ownerUserId,
                chatId = receipt.chatId,
                watermarkMessageId = receipt.watermarkMessageId,
                watermarkTimestamp = receipt.watermarkTimestamp,
                groupRevision = receipt.groupRevision,
            ),
        )
    }

    override suspend fun clear(ownerUserId: String, chatId: String, watermarkMessageId: String) {
        dao.clearIfMatches(ownerUserId, chatId, watermarkMessageId)
    }
}
