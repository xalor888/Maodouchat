package com.maodouchat.server.plugins

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// 路由级限流器：每 key 滑窗计数，桶数有上限、满时按节流扫过期桶。
// 生产侧见 RoutingHelpers.BoundedRateLimiter。
private class BoundedOracle243(
    val maxBuckets: Int,
    val windowMs: Long,
    val sweepIntervalMs: Long,
) {
    val buckets = linkedMapOf<String, MutableList<Long>>()
    var lastSweep = Long.MIN_VALUE

    fun permitsUsed(): Int = buckets.size

    fun acquire(key: String, maxPerMinute: Int, now: Long): Boolean {
        val normalizedKey = key.takeIf(String::isNotBlank) ?: return false
        if (maxPerMinute <= 0) return false
        val windowStart = now - windowMs
        if (permitsUsed() == maxBuckets) sweepIfDue(now, windowStart)
        val timestamps = buckets[normalizedKey] ?: run {
            if (permitsUsed() >= maxBuckets) return false
            mutableListOf<Long>().also { buckets[normalizedKey] = it }
        }
        timestamps.removeAll { it < windowStart }
        if (timestamps.size < maxPerMinute) {
            timestamps.add(now)
            return true
        }
        return false
    }

    fun allowPreKeyFetch(requesterId: String, targetUserId: String, now: Long): Boolean =
        acquire("$requesterId:$targetUserId", 10, now)

    fun reset(key: String): Boolean {
        val normalizedKey = key.takeIf(String::isNotBlank) ?: return false
        return buckets.remove(normalizedKey) != null
    }

    fun sweepIfDue(now: Long, windowStart: Long) {
        if (lastSweep != Long.MIN_VALUE && now >= lastSweep && now - lastSweep < sweepIntervalMs) return
        lastSweep = now
        val it = buckets.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            entry.value.removeAll { t -> t < windowStart }
            if (entry.value.isEmpty()) it.remove()
        }
    }
}

private sealed interface BoundedOp243 {
    data class Acquire(val key: String, val max: Int, val now: Long) : BoundedOp243
    data class Reset(val key: String) : BoundedOp243
    data class PreKey(val a: String, val b: String, val now: Long) : BoundedOp243
}

class BoundedRateLimiterFuzzTest {

    @Test
    fun randomAcquireAgainstOracle() {
        val random = Random(24302)
        val limiter = BoundedRateLimiter(maxBuckets = 3, windowMs = 1_000L, capacitySweepIntervalMs = 1_000L)
        val oracle = BoundedOracle243(maxBuckets = 3, windowMs = 1_000L, sweepIntervalMs = 1_000L)
        val keys = listOf("alice", "bob", "carol", "dave", "", "   ")
        var now = 1_000_000L
        repeat(500) {
            now += random.nextLong(0, 700)
            val op: BoundedOp243 = when (random.nextInt(10)) {
                in 0..6 -> BoundedOp243.Acquire(keys.random(random), random.nextInt(-1, 6), now)
                7 -> BoundedOp243.Reset(keys.random(random))
                else -> BoundedOp243.PreKey(keys.random(random), keys.random(random), now)
            }
            val expected = when (op) {
                is BoundedOp243.Acquire -> oracle.acquire(op.key, op.max, op.now)
                is BoundedOp243.Reset -> oracle.reset(op.key)
                is BoundedOp243.PreKey -> oracle.allowPreKeyFetch(op.a, op.b, op.now)
            }
            val actual = when (op) {
                is BoundedOp243.Acquire -> limiter.acquire(op.key, op.max, op.now)
                is BoundedOp243.Reset -> limiter.reset(op.key)
                is BoundedOp243.PreKey -> limiter.allowPreKeyFetch(op.a, op.b, op.now)
            }
            assertEquals(expected, actual, "op=$op permits=${oracle.permitsUsed()}")
            assertEquals(oracle.permitsUsed(), oracle.buckets.size)
        }
    }

    @Test
    fun windowExpiryBoundaryIsStrict() {
        val limiter = BoundedRateLimiter(maxBuckets = 10, windowMs = 1_000L)
        val base = 2_000_000L
        repeat(3) { assertTrue(limiter.acquire("k", 3, base)) }
        assertFalse(limiter.acquire("k", 3, base))
        assertFalse(limiter.acquire("k", 3, base + 999))
        // 窗口起点处的时间戳仍算在窗内（驱逐条件是严格小于），base+1000 时还不走。
        assertFalse(limiter.acquire("k", 3, base + 1_000))
        assertTrue(limiter.acquire("k", 3, base + 1_001))
        repeat(2) { assertTrue(limiter.acquire("k", 3, base + 1_001)) }
        assertFalse(limiter.acquire("k", 3, base + 1_001))
        assertFalse(limiter.acquire("k", 3, base + 2_001))
        assertTrue(limiter.acquire("k", 3, base + 2_002))
    }

    @Test
    fun capacitySweepReleasesEmptyBuckets() {
        val limiter = BoundedRateLimiter(maxBuckets = 2, windowMs = 1_000L, capacitySweepIntervalMs = 1_000L)
        val base = 3_000_000L
        assertTrue(limiter.acquire("a", 1, base))
        assertTrue(limiter.acquire("b", 1, base))
        assertFalse(limiter.acquire("c", 1, base))
        // 500ms 后仍在扫间隔内：扫被跳过，新桶拿不到许可。
        assertFalse(limiter.acquire("c", 1, base + 500))
        // 窗口已过且扫间隔已过：扫清掉 a/b 两个空桶，新键拿到许可。
        assertTrue(limiter.acquire("c", 1, base + 1_500))
        assertTrue(limiter.acquire("d", 1, base + 1_500))
        assertFalse(limiter.acquire("e", 1, base + 1_500))
    }

    @Test
    fun blankKeyAndNonPositiveLimit() {
        val limiter = BoundedRateLimiter(maxBuckets = 2, windowMs = 1_000L)
        assertFalse(limiter.acquire("", 10, 4_000_000L))
        assertFalse(limiter.acquire("   ", 10, 4_000_000L))
        assertFalse(limiter.acquire("k", 0, 4_000_000L))
        assertFalse(limiter.acquire("k", -3, 4_000_000L))
        assertFalse(limiter.reset(""))
        assertFalse(limiter.reset("missing"))
        assertTrue(limiter.acquire("k", 1, 4_000_000L))
        assertTrue(limiter.reset("k"))
        assertFalse(limiter.reset("k"))
        assertTrue(limiter.acquire("k", 1, 4_000_000L))
        // acquireSendCodeIp 不带 now 参数、走真实时间：只断言与时间无关的两条。
        assertFalse(limiter.acquireSendCodeIp("", 20))
        val fresh = BoundedRateLimiter(maxBuckets = 2, windowMs = 1_000L)
        assertTrue(fresh.acquireSendCodeIp("1.2.3.4", 1))
        assertFalse(fresh.acquireSendCodeIp("1.2.3.4", 1))
    }
}
