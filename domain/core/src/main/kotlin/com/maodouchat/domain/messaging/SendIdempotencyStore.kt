package com.maodouchat.domain.messaging

import com.maodouchat.core.model.MessageType
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class SendIdempotencyRecord(
    val ownerUserId: String,
    val idempotencyKey: String,
    val localMessageId: String,
    val conversationId: String,
    val body: String,
    val type: MessageType,
    val createdAt: Long,
)

sealed interface SendIdempotencyClaim {
    data class Owned(val record: SendIdempotencyRecord) : SendIdempotencyClaim
    data class Existing(val record: SendIdempotencyRecord) : SendIdempotencyClaim
}

/**
 * 发送幂等台账。`claim` 必须以唯一约束/原子插入实现：
 * 同一 `(ownerUserId, idempotencyKey)` 只有首个调用拿到 [SendIdempotencyClaim.Owned]，
 * 其余拿到首次记录，避免 check-then-act 的 TOCTOU。
 */
interface SendIdempotencyStore {
    suspend fun claim(record: SendIdempotencyRecord): SendIdempotencyClaim

    suspend fun release(ownerUserId: String, idempotencyKey: String)

    /** 只保留每个账号最近 [keep] 条，防止幂等台账无界增长。 */
    suspend fun prune(ownerUserId: String, keep: Int)
}

/** 测试/无持久化依赖时的有界内存实现；生产装配使用 Room 版。 */
class InMemorySendIdempotencyStore(
    private val maxEntriesPerOwner: Int = 256,
) : SendIdempotencyStore {
    private val mutex = Mutex()
    private val rows = LinkedHashMap<Pair<String, String>, SendIdempotencyRecord>()

    override suspend fun claim(record: SendIdempotencyRecord): SendIdempotencyClaim = mutex.withLock {
        val key = record.ownerUserId to record.idempotencyKey
        val existing = rows[key]
        if (existing != null) {
            SendIdempotencyClaim.Existing(existing)
        } else {
            rows[key] = record
            pruneLocked(record.ownerUserId, maxEntriesPerOwner)
            SendIdempotencyClaim.Owned(record)
        }
    }

    override suspend fun release(ownerUserId: String, idempotencyKey: String) {
        mutex.withLock { rows.remove(ownerUserId to idempotencyKey) }
    }

    override suspend fun prune(ownerUserId: String, keep: Int) {
        mutex.withLock { pruneLocked(ownerUserId, keep) }
    }

    private fun pruneLocked(ownerUserId: String, keep: Int) {
        val overflow = rows.keys
            .filter { it.first == ownerUserId }
            .dropLast(keep.coerceAtLeast(0))
        overflow.forEach(rows::remove)
    }
}
