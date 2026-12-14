package com.maodouchat.server.plugins

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 滑窗语义的安全网：桶内时间戳按升序维护后，「最老一条」= 队首、过期 = 前缀出窗。
 *
 * 这些断言不依赖实现细节（只在公开 API 上观察），但能钉住重写后的行为与旧实现
 * （`removeAll { it < windowStart }` + `minOrNull()`）逐字一致——包括窗口边界那条
 * 「恰好 60000ms 前的不算过期」和乱序时钟（测试注入）下 retry-after 仍取真正最早的时间戳。
 */
class GlobalRateLimiterWindowTest {

    private var limiter: GlobalRateLimiter? = null
    private var lifecycleId: Long? = null

    private fun newLimiter(maxPerMinute: Int): GlobalRateLimiter {
        val created = GlobalRateLimiter(maxPerMinute)
        lifecycleId = created.start()
        limiter = created
        return created
    }

    @AfterTest
    fun tearDown() {
        val instance = limiter
        val id = lifecycleId
        if (instance != null && id != null) instance.shutdown(id)
        limiter = null
        lifecycleId = null
    }

    @Test
    fun `window boundary is strict less-than and retry-after uses the earliest timestamp`() {
        val limiter = newLimiter(maxPerMinute = 3)
        val start = 1_000L
        repeat(3) { assertTrue(limiter.tryAcquire("1.2.3.4", start).allowed) }

        val rejected = limiter.tryAcquire("1.2.3.4", start)
        assertFalse(rejected.allowed)
        assertEquals(60L, rejected.retryAfterSeconds, "最早一条在 start，窗口还差 60000ms")

        // 恰好 +60000ms 时 windowStart == start，`it < windowStart` 为假，仍未过期。
        assertFalse(limiter.tryAcquire("1.2.3.4", start + 60_000L).allowed)
        // 再晚 1ms 才释放。
        val freed = limiter.tryAcquire("1.2.3.4", start + 60_001L)
        assertTrue(freed.allowed)
        assertEquals(2, freed.remaining)
    }

    @Test
    fun `out-of-order timestamps still report the true earliest entry`() {
        val limiter = newLimiter(maxPerMinute = 3)
        assertTrue(limiter.tryAcquire("1.2.3.4", 5_000L).allowed)
        assertTrue(limiter.tryAcquire("1.2.3.4", 4_000L).allowed) // 时钟回拨
        assertTrue(limiter.tryAcquire("1.2.3.4", 6_000L).allowed)

        val rejected = limiter.tryAcquire("1.2.3.4", 6_100L)
        assertFalse(rejected.allowed)
        // 最老的是 4000：4000 + 60000 - 6100 = 57900ms → ceil 58s。
        assertEquals(58L, rejected.retryAfterSeconds)
    }

    @Test
    fun `large window fills without losing count and releases as a prefix`() {
        val limiter = newLimiter(maxPerMinute = 10_000)
        val start = 2_000L
        repeat(10_000) { i ->
            assertTrue(limiter.tryAcquire("burst", start + i).allowed, "第 $i 条应放行")
        }
        val rejected = limiter.tryAcquire("burst", start + 9_999L)
        assertFalse(rejected.allowed)
        assertEquals(0, rejected.remaining)
        assertNotNull(rejected.retryAfterSeconds)

        // 队首出窗后应立刻腾出配额（前缀删除，不依赖全表重扫）。
        val later = limiter.tryAcquire("burst", start + 60_001L)
        assertTrue(later.allowed)
        assertEquals(0, later.remaining, "只剩一条已过期，插入后重新打满")
    }
}
