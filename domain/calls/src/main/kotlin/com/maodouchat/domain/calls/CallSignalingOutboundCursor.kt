package com.maodouchat.domain.calls

/**
 * P03 / P1-CALL-01：本端通话信令游标。每次新通话 [begin] 抬升 epoch 并清空所有目标的序号；
 * 每条出站信令按 (callId, toUserId) 独立递增 sequence，并与服务端 (fromUserId, callId, toUserId)
 * 水位三元组对齐，保证群呼里一个成员的序号不会推进另一个成员的水位。
 */
class CallSignalingOutboundCursor {
    private data class Target(val callId: String, val toUserId: String)

    private val lock = Any()

    @Volatile
    private var epoch: Long = 0L
    private val sequences = mutableMapOf<Target, Long>()

    fun begin(epochSeed: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            epoch = epochSeed.coerceAtLeast(1L)
            sequences.clear()
        }
    }

    fun clear() {
        synchronized(lock) {
            epoch = 0L
            sequences.clear()
        }
    }

    fun currentEpoch(): Long = epoch

    fun next(callId: String, toUserId: String, type: String): Ticket = synchronized(lock) {
        val activeEpoch = epoch.coerceAtLeast(1L)
        if (epoch == 0L) epoch = activeEpoch
        val target = Target(callId, toUserId)
        val seq = (sequences[target] ?: 0L) + 1L
        sequences[target] = seq
        val normalized = CallReliabilityPolicy.normalizeSignalingType(type)
        Ticket(
            epoch = activeEpoch,
            sequence = seq,
            idempotencyKey = "$callId|$toUserId|$activeEpoch|$seq|$normalized",
        )
    }
}
