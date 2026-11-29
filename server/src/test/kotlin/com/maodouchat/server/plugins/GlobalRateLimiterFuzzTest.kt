package com.maodouchat.server.plugins

import com.maodouchat.server.common.RateLimitStats
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

// 全局限流器：每 IP 滑窗计数 + Retry-After/余量决策 + 生命周期开关。
// 生产侧见 GlobalRateLimiter。
private class GlobalOracle243(val maxPerMinute: Int, val maxBuckets: Int = 100_000) {
    val buckets = linkedMapOf<String, MutableList<Long>>()
    var allowedCount = 0L
    var rejectedCount = 0L
    var capacityRejections = 0L
    var bucketCount = 0
    var lastSweep = Long.MIN_VALUE
    var closed = false
    val activeLifecycleIds = linkedSetOf<Long>()
    var lastLifecycleId = 0L

    fun tryAcquire(ip: String, now: Long): RateLimitDecision {
        check(!closed) { "Rate limiter is shut down" }
        val bucketKey = ip.trim().ifBlank { "unknown" }
        val windowStart = now - 60_000L
        if (bucketCount >= maxBuckets) sweepIfDue(now)
        var count = 0
        var oldest: Long? = null
        var allowed = false
        var capacityRejected = false
        val mapped: MutableList<Long>? = if (buckets.containsKey(bucketKey)) {
            buckets.getValue(bucketKey)
        } else if (reserveBucket()) {
            mutableListOf<Long>().also { buckets[bucketKey] = it }
        } else {
            capacityRejected = true
            null
        }
        if (mapped == null) {
            rejectedCount++
            if (capacityRejected) capacityRejections++
            return RateLimitDecision(allowed = false, retryAfterSeconds = 1, remaining = 0)
        }
        mapped.removeAll { it < windowStart }
        if (mapped.size < maxPerMinute) {
            mapped.add(now)
            allowed = true
        }
        count = mapped.size
        oldest = mapped.minOrNull()
        return if (allowed) {
            allowedCount++
            RateLimitDecision(true, null, (maxPerMinute - count).coerceAtLeast(0))
        } else {
            rejectedCount++
            RateLimitDecision(false, retryAfterSeconds243(oldest, now), 0)
        }
    }

    fun retryAfterSeconds243(oldest: Long?, now: Long): Long {
        val ms = oldest?.let { it + 60_000L - now }?.coerceAtLeast(1L) ?: 1L
        return ((ms + 999) / 1000).coerceAtLeast(1L)
    }

    fun start(): Long {
        check(!closed) { "Rate limiter is shut down" }
        do {
            lastLifecycleId = if (lastLifecycleId == Long.MAX_VALUE) 1L else lastLifecycleId + 1L
        } while (lastLifecycleId in activeLifecycleIds)
        activeLifecycleIds += lastLifecycleId
        return lastLifecycleId
    }

    fun shutdown(lifecycleId: Long) {
        if (!activeLifecycleIds.remove(lifecycleId) || activeLifecycleIds.isNotEmpty()) return
        if (closed) return
        closed = true
        buckets.clear()
        bucketCount = 0
    }

    fun snapshot(): RateLimitStats = RateLimitStats(
        allowed = allowedCount,
        rejected = rejectedCount,
        totalBuckets = buckets.size,
        maxBuckets = maxBuckets,
        maxPerMinute = maxPerMinute,
    )

    private fun reserveBucket(): Boolean {
        if (bucketCount >= maxBuckets) return false
        bucketCount++
        return true
    }

    fun sweepIfDue(now: Long) {
        if (lastSweep != Long.MIN_VALUE && now >= lastSweep && now - lastSweep < 1_000L) return
        lastSweep = now
        val windowStart = now - 60_000L
        val it = buckets.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            // 整桶过期才清，不逐条驱逐在窗内的剩余时间戳。
            if (entry.value.isEmpty() || entry.value.all { t -> t < windowStart }) {
                bucketCount--
                it.remove()
            }
        }
    }
}

private sealed interface GlobalOp243 {
    data class TryAcquire(val ip: String, val now: Long) : GlobalOp243
    data class Acquire(val ip: String, val now: Long) : GlobalOp243
    data class Allow(val ip: String, val now: Long) : GlobalOp243
    data object Start : GlobalOp243
    data class Shutdown(val id: Long) : GlobalOp243
    data object Snapshot : GlobalOp243
}

class GlobalRateLimiterFuzzTest {

    @Test
    fun randomTryAcquireAgainstOracle() {
        val random = Random(24303)
        val limiter = GlobalRateLimiter(maxPerMinute = 3)
        val oracle = GlobalOracle243(maxPerMinute = 3)
        val ips = listOf("10.0.0.1", "10.0.0.2", " 10.0.0.1 ", "", "   ", "\u00a0", "10.0.0.3")
        var now = System.currentTimeMillis()
        val started = mutableListOf<Long>()
        repeat(500) {
            now += random.nextLong(0, 2_000)
            // 关闭后 Start/tryAcquire 会抛，只做 Shutdown/Snapshot。
            val op: GlobalOp243 = if (oracle.closed) {
                if (started.isEmpty()) GlobalOp243.Snapshot else GlobalOp243.Shutdown(started.random(random))
            } else when (random.nextInt(10)) {
                in 0..5 -> GlobalOp243.TryAcquire(ips.random(random), now)
                6 -> GlobalOp243.Acquire(ips.random(random), now)
                7 -> GlobalOp243.Allow(ips.random(random), now)
                8 -> GlobalOp243.Start
                else -> if (started.isEmpty()) GlobalOp243.Snapshot else GlobalOp243.Shutdown(started.random(random))
            }
            when (op) {
                is GlobalOp243.TryAcquire -> assertEquals(oracle.tryAcquire(op.ip, op.now), limiter.tryAcquire(op.ip, op.now), "op=$op")
                is GlobalOp243.Acquire -> assertEquals(oracle.tryAcquire(op.ip, op.now).allowed, limiter.acquire(op.ip, op.now), "op=$op")
                is GlobalOp243.Allow -> assertEquals(oracle.tryAcquire(op.ip, op.now).allowed, limiter.allow(op.ip, op.now), "op=$op")
                is GlobalOp243.Start -> {
                    val expected = oracle.start()
                    val actual = limiter.start()
                    assertEquals(expected, actual, "op=$op")
                    started += actual
                }
                is GlobalOp243.Shutdown -> {
                    oracle.shutdown(op.id)
                    limiter.shutdown(op.id)
                    assertEquals(oracle.closed, limiter.isShutdown, "op=$op")
                    assertEquals(oracle.snapshot(), limiter.snapshot(), "op=$op")
                }
                is GlobalOp243.Snapshot -> assertEquals(oracle.snapshot(), limiter.snapshot(), "op=$op")
            }
            if (!oracle.closed) {
                assertEquals(oracle.snapshot(), limiter.snapshot())
                assertEquals(oracle.snapshot(), limiter.stats())
            }
        }
    }

    @Test
    fun retryAfterAndRemaining() {
        val limiter = GlobalRateLimiter(maxPerMinute = 3)
        val base = System.currentTimeMillis()
        val first = limiter.tryAcquire("1.2.3.4", base)
        assertEquals(RateLimitDecision(true, null, 2), first)
        assertEquals(RateLimitDecision(true, null, 1), limiter.tryAcquire("1.2.3.4", base))
        assertEquals(RateLimitDecision(true, null, 0), limiter.tryAcquire("1.2.3.4", base))
        val rejected = limiter.tryAcquire("1.2.3.4", base + 1_000)
        assertFalse(rejected.allowed)
        assertEquals(0, rejected.remaining)
        // 最老时间戳 base 在 base+61000 才出窗，剩余 59000ms → 59 秒。
        assertEquals(59L, rejected.retryAfterSeconds)
        val later = limiter.tryAcquire("1.2.3.4", base + 60_001)
        assertTrue(later.allowed)
        assertEquals(2, later.remaining)
        assertNull(later.retryAfterSeconds)
    }

    @Test
    fun lifecycleShutdownClearsAndLocks() {
        val limiter = GlobalRateLimiter(maxPerMinute = 2)
        val now = System.currentTimeMillis()
        assertTrue(limiter.tryAcquire("9.9.9.9", now).allowed)
        val first = limiter.start()
        val second = limiter.start()
        assertEquals(1L, first)
        assertEquals(2L, second)
        limiter.shutdown(first)
        assertFalse(limiter.isShutdown)
        assertTrue(limiter.tryAcquire("9.9.9.9", now).allowed)
        limiter.shutdown(second)
        assertTrue(limiter.isShutdown)
        assertEquals(0, limiter.snapshot().totalBuckets)
        assertFailsWith<IllegalStateException> { limiter.tryAcquire("9.9.9.9", now) }
        assertFailsWith<IllegalStateException> { limiter.start() }
        limiter.shutdown(second)
        assertTrue(limiter.isShutdown)
    }

    @Test
    fun blankIpSharesUnknownBucketAndZeroBudget() {
        val limiter = GlobalRateLimiter(maxPerMinute = 2)
        val now = System.currentTimeMillis()
        assertTrue(limiter.tryAcquire("", now).allowed)
        assertTrue(limiter.tryAcquire("   ", now).allowed)
        // 空白与全空白 IP 共用 unknown 桶：第三次已满。
        assertFalse(limiter.tryAcquire("\u00a0", now).allowed)
        assertFalse(limiter.tryAcquire("unknown", now).allowed)
        assertEquals(2L, limiter.snapshot().allowed)
        assertEquals(2L, limiter.snapshot().rejected)
        assertEquals(1, limiter.snapshot().totalBuckets)
        val zero = GlobalRateLimiter(maxPerMinute = 0)
        val decision = zero.tryAcquire("1.1.1.1", now)
        assertFalse(decision.allowed)
        assertEquals(1L, decision.retryAfterSeconds)
        assertEquals(0, decision.remaining)
    }

    @Test
    fun capacitySweepReleasesExpiredBuckets() {
        System.setProperty("RATE_LIMIT_MAX_BUCKETS", "2")
        try {
            val limiter = GlobalRateLimiter(maxPerMinute = 5)
            assertEquals(2, limiter.snapshot().maxBuckets)
            val base = System.currentTimeMillis()
            assertTrue(limiter.tryAcquire("a", base).allowed)
            assertTrue(limiter.tryAcquire("b", base).allowed)
            val full = limiter.tryAcquire("c", base)
            assertFalse(full.allowed)
            assertEquals(1L, full.retryAfterSeconds)
            // 500ms 后仍在扫间隔内：新桶拿不到许可。
            assertFalse(limiter.tryAcquire("c", base + 500).allowed)
            // 窗口已过且扫间隔已过：扫清掉两个过期整桶。
            assertTrue(limiter.tryAcquire("c", base + 61_000).allowed)
            assertEquals(1, limiter.snapshot().totalBuckets)
        } finally {
            System.clearProperty("RATE_LIMIT_MAX_BUCKETS")
        }
    }
}
