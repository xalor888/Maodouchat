package com.maodouchat.data.local

import com.maodouchat.data.local.dao.SendIdempotencyDao
import com.maodouchat.data.local.entity.SendIdempotencyEntity
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.SendIdempotencyClaim
import com.maodouchat.domain.messaging.SendIdempotencyRecord
import com.maodouchat.domain.messaging.SendIdempotencyStore

internal class RoomSendIdempotencyStore(
    private val dao: SendIdempotencyDao,
) : SendIdempotencyStore {

    override suspend fun claim(record: SendIdempotencyRecord): SendIdempotencyClaim {
        val row = record.toEntity()
        repeat(3) {
            if (dao.insertIfAbsent(row) != -1L) {
                return SendIdempotencyClaim.Owned(record)
            }
            val existing = dao.get(record.ownerUserId, record.idempotencyKey)
            if (existing != null) return SendIdempotencyClaim.Existing(existing.toRecord())
        }
        val existing = dao.get(record.ownerUserId, record.idempotencyKey)
            ?: error("send_idempotency_claim_lost")
        return SendIdempotencyClaim.Existing(existing.toRecord())
    }

    override suspend fun release(ownerUserId: String, idempotencyKey: String) {
        dao.release(ownerUserId, idempotencyKey)
    }

    override suspend fun prune(ownerUserId: String, keep: Int) {
        dao.prune(ownerUserId, keep.coerceAtLeast(0))
    }

    private fun SendIdempotencyRecord.toEntity() = SendIdempotencyEntity(
        ownerUserId = ownerUserId,
        idempotencyKey = idempotencyKey,
        localMessageId = localMessageId,
        conversationId = conversationId,
        body = body,
        type = type.name,
        createdAt = createdAt,
    )

    private fun SendIdempotencyEntity.toRecord() = SendIdempotencyRecord(
        ownerUserId = ownerUserId,
        idempotencyKey = idempotencyKey,
        localMessageId = localMessageId,
        conversationId = conversationId,
        body = body,
        type = MessageType.fromWire(type),
        createdAt = createdAt,
    )
}
