package com.maodouchat.server.repository

import com.maodouchat.server.db.SignalingMessages
import com.maodouchat.server.db.SignalingWatermarks
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.service.Cursor
import com.maodouchat.server.service.isUniqueViolation
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.less
import org.jetbrains.exposed.sql.SqlExpressionBuilder.lessEq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.or
import java.util.UUID

/** 单调准入后的落库结果。 */
sealed interface SignalingStoreOutcome {
    data class Stored(val id: String) : SignalingStoreOutcome

    /** 请求的 (epoch, sequence) 落后于该 (发送方, callId, 收件人) 已接受的水位。 */
    data object Stale : SignalingStoreOutcome
}

/**
 * 单调准入 + 落库（同一事务）。
 *
 * 水位在 `signaling_watermarks`，与消息队列解耦：`consume` 只删队列表行，终端信令只清同 call
 * 的队列行，都不会回退水位。并发首次写入同一 (发送方, callId, 收件人) 时两个事务都可能看不到水位行，
 * 后提交者会撞主键；在事务外捕获唯一冲突并重试一次，此时水位行已存在，按单调规则重新判定。
 *
 * 无 callId / 遗留 (0,0) 不参与水位（[CallSignalingOrderPolicy] 的既有语义）。
 */
suspend fun SignalingRepository.storeMonotonic(
    fromUserId: String,
    toUserId: String,
    type: String,
    payload: String,
    callId: String,
    groupId: String = "",
    groupMemberIds: List<String> = emptyList(),
    groupInvite: Boolean = false,
    epoch: Long = 0,
    sequence: Long = 0,
    idempotencyKey: String = "",
    terminal: Boolean = false,
): SignalingStoreOutcome {
    suspend fun attempt(): SignalingStoreOutcome = storeMonotonicOnce(
        fromUserId, toUserId, type, payload, callId, groupId, groupMemberIds, groupInvite,
        epoch, sequence, idempotencyKey, terminal,
    )
    return try {
        attempt()
    } catch (error: Exception) {
        // PostgreSQL 的唯一冲突会 abort 整个事务，必须在事务外重试。
        if (!isUniqueViolation(error)) throw error
        attempt()
    }
}

private suspend fun SignalingRepository.storeMonotonicOnce(
    fromUserId: String,
    toUserId: String,
    type: String,
    payload: String,
    callId: String,
    groupId: String,
    groupMemberIds: List<String>,
    groupInvite: Boolean,
    epoch: Long,
    sequence: Long,
    idempotencyKey: String,
    terminal: Boolean,
): SignalingStoreOutcome = serverTransaction {
    if (!admitInTx(fromUserId, callId, toUserId, epoch, sequence)) {
        return@serverTransaction SignalingStoreOutcome.Stale
    }
    val normalizedType = if (terminal) {
        val lowered = type.lowercase()
        require(lowered in TERMINAL_SIGNAL_TYPES) { "not_terminal_signal:$type" }
        lowered
    } else {
        type
    }
    val id = storeInTx(
        fromUserId, toUserId, normalizedType, payload, callId, groupId, groupMemberIds, groupInvite,
        epoch, sequence, idempotencyKey,
    )
    if (terminal && callId.isNotBlank()) {
        clearForCallExcludingInTx(fromUserId, toUserId, callId, id)
    }
    SignalingStoreOutcome.Stored(id)
}

/**
 * 原子推进水位；返回 false 表示请求落后于已接受水位。
 *
 * 条件 UPDATE 一条语句同时完成「比较 + 推进」，并发请求由数据库行锁串行化：
 * - 更新 1 行 → 接受（含相同 cursors 的幂等重放）；
 * - 更新 0 行且水位行存在 → 更旧，拒绝；
 * - 更新 0 行且不存在 → 首次写入，INSERT（并发撞主键由 [storeMonotonic] 重试）。
 */
private fun SignalingRepository.admitInTx(
    fromUserId: String,
    callId: String,
    toUserId: String,
    epoch: Long,
    sequence: Long,
): Boolean {
    if (callId.isBlank()) return true
    if (epoch == 0L && sequence == 0L) return true
    val now = System.currentTimeMillis()
    val keyFilter = watermarkKeyFilter(fromUserId, callId, toUserId)
    val updated = SignalingWatermarks.update({
        keyFilter and (
            (SignalingWatermarks.maxEpoch less epoch) or
                ((SignalingWatermarks.maxEpoch eq epoch) and (SignalingWatermarks.maxSequence lessEq sequence))
            )
    }) {
        it[maxEpoch] = epoch
        it[maxSequence] = sequence
        it[updatedAt] = now
    }
    if (updated > 0) return true

    val current = SignalingWatermarks
        .select(SignalingWatermarks.maxEpoch, SignalingWatermarks.maxSequence)
        .where { keyFilter }
        .forUpdate()
        .firstOrNull()
    if (current != null) {
        val currentEpoch = current[SignalingWatermarks.maxEpoch]
        val currentSequence = current[SignalingWatermarks.maxSequence]
        if (epoch < currentEpoch || (epoch == currentEpoch && sequence < currentSequence)) {
            return false
        }
        SignalingWatermarks.update({ keyFilter }) {
            it[maxEpoch] = epoch
            it[maxSequence] = sequence
            it[updatedAt] = now
        }
        return true
    }

    SignalingWatermarks.insert {
        it[SignalingWatermarks.fromUserId] = fromUserId
        it[SignalingWatermarks.callId] = callId
        it[SignalingWatermarks.toUserId] = toUserId
        it[maxEpoch] = epoch
        it[maxSequence] = sequence
        it[updatedAt] = now
    }
    return true
}

/**
 * 同 callId + 发送方 + 收件人的已接受水位；无记录（含遗留 0/0 从未写过水位）时 null。
 *
 * 只读水位表，不读消息队列，这正是「pending 被取走后仍能拒绝旧信令」的关键。
 */
suspend fun SignalingRepository.latestCursor(callId: String, fromUserId: String, toUserId: String): Cursor? {
    if (callId.isBlank() || fromUserId.isBlank() || toUserId.isBlank()) return null
    return serverTransaction {
        SignalingWatermarks.selectAll().where {
            watermarkKeyFilter(fromUserId, callId, toUserId)
        }.firstOrNull()?.let {
            Cursor(it[SignalingWatermarks.maxEpoch], it[SignalingWatermarks.maxSequence])
        }
    }
}

private fun watermarkKeyFilter(fromUserId: String, callId: String, toUserId: String): Op<Boolean> =
    (SignalingWatermarks.fromUserId eq fromUserId) and
        (SignalingWatermarks.callId eq callId) and
        (SignalingWatermarks.toUserId eq toUserId)

internal fun SignalingRepository.storeInTx(
    fromUserId: String,
    toUserId: String,
    type: String,
    payload: String,
    callId: String,
    groupId: String,
    groupMemberIds: List<String>,
    groupInvite: Boolean,
    epoch: Long,
    sequence: Long,
    idempotencyKey: String,
): String {
    purgeStaleInTx()
    // 幂等：同 sender + callId + 收件人已存同一 idempotencyKey 时复用既有行，避免重试产生重复信令；
    // 收件人必须参与匹配，各目标独立编号后，不同成员的 (epoch, sequence, type) 可能相同。
    if (idempotencyKey.isNotBlank()) {
        SignalingMessages.selectAll().where {
            (SignalingMessages.idempotencyKey eq idempotencyKey) and
                (SignalingMessages.fromUserId eq fromUserId) and
                (SignalingMessages.callId eq callId) and
                (SignalingMessages.toUserId eq toUserId)
        }.firstOrNull()?.let { return it[SignalingMessages.id] }
    }
    val id = "sig_${UUID.randomUUID()}"
    SignalingMessages.insert {
        it[SignalingMessages.id] = id
        it[SignalingMessages.fromUserId] = fromUserId
        it[SignalingMessages.toUserId] = toUserId
        it[SignalingMessages.callId] = callId
        it[SignalingMessages.groupId] = groupId
        it[SignalingMessages.groupMemberIds] = groupMemberIds.joinToString(",")
        it[SignalingMessages.groupInvite] = groupInvite
        it[SignalingMessages.type] = type
        it[SignalingMessages.payload] = payload
        it[SignalingMessages.epoch] = epoch
        it[SignalingMessages.sequence] = sequence
        it[SignalingMessages.idempotencyKey] = idempotencyKey
        it[SignalingMessages.timestamp] = System.currentTimeMillis()
    }
    return id
}
