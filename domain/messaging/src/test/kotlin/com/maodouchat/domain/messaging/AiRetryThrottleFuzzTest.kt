package com.maodouchat.domain.messaging

import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// ---------- model ----------

// 测试内时钟：所有记录都发生在同一轮测试的毫秒级窗口内，远小于 30s/60s 的最小间隔，
// 因此已记录的键恒被挡、全局窗口恒不满 60 分钟；模型只跟踪“记过哪些键 + 全局记了几次”。
// 全局上限取代码里的 240（AiRetryPolicy 的 KDoc 写的 200 是旧数，以代码为准）。
private class ThrottleModel217 {
    val recorded = mutableSetOf<String>()
    var globalRecords = 0

    fun intervalOf(category: AiRetryPolicyCategory): Long =
        if (category == AiRetryPolicyCategory.LIGHT) 30_000L else 60_000L

    fun key(chatId: String, category: AiRetryPolicyCategory): String = "$category:$chatId"

    fun record(chatId: String, category: AiRetryPolicyCategory) {
        recorded += key(chatId, category)
        globalRecords++
    }

    fun clear() {
        recorded.clear()
        globalRecords = 0
    }

    fun canCallNow(chatId: String, category: AiRetryPolicyCategory): Boolean =
        key(chatId, category) !in recorded && globalRecords < 240

    // remaining：已记键取 (0, interval]；全局满时取 (0, 3600000]；两者都无为 0。
    fun remainingRange(chatId: String, category: AiRetryPolicyCategory): LongRange =
        when {
            globalRecords >= 240 -> 1L..3_600_000L
            key(chatId, category) in recorded -> 1L..intervalOf(category)
            else -> 0L..0L
        }
}

private val THROTTLE_CHATS217 = listOf("c1", "c2", "c3", "", "x".repeat(64))
private val THROTTLE_CATS217 = listOf(AiRetryPolicyCategory.LIGHT, AiRetryPolicyCategory.HEAVY)

// ---------- tests ----------

class AiRetryThrottleFuzzTest {

    @Test
    fun randomSequences() {
        val r = Random(217301)
        repeat(12) {
            AiRetryThrottle.clearSession()
            val m = ThrottleModel217()
            repeat(120) {
                val chat = THROTTLE_CHATS217[r.nextInt(THROTTLE_CHATS217.size)]
                val cat = THROTTLE_CATS217[r.nextInt(THROTTLE_CATS217.size)]
                when (r.nextInt(100)) {
                    in 0..39 -> {
                        AiRetryThrottle.recordCall(chat, cat)
                        m.record(chat, cat)
                    }
                    in 40..69 -> assertEquals(
                        m.canCallNow(chat, cat),
                        AiRetryThrottle.canCallNow(chat, cat),
                        "canCallNow($chat, $cat) 在已记 ${m.recorded.size} 键、全局 ${m.globalRecords} 次后",
                    )
                    in 70..89 -> {
                        val got = AiRetryThrottle.remainingDelayMs(chat, cat)
                        assertTrue(
                            got in m.remainingRange(chat, cat),
                            "remainingDelayMs($chat, $cat)=$got 不在 ${m.remainingRange(chat, cat)} 内",
                        )
                    }
                    else -> {
                        AiRetryThrottle.clearSession()
                        m.clear()
                    }
                }
            }
            AiRetryThrottle.clearSession()
        }
    }

    @Test
    fun globalWindowCap() {
        AiRetryThrottle.clearSession()
        repeat(239) { AiRetryThrottle.recordCall("g$it", AiRetryPolicyCategory.LIGHT) }
        assertTrue(AiRetryThrottle.canCallNow("fresh", AiRetryPolicyCategory.LIGHT))
        AiRetryThrottle.recordCall("g239", AiRetryPolicyCategory.LIGHT)
        assertEquals(false, AiRetryThrottle.canCallNow("fresh", AiRetryPolicyCategory.LIGHT))
        // 全局满与单键无关：HEAVY 键没记过，照样被全局窗口挡住。
        assertEquals(false, AiRetryThrottle.canCallNow("g0", AiRetryPolicyCategory.HEAVY))
        val remaining = AiRetryThrottle.remainingDelayMs("fresh", AiRetryPolicyCategory.LIGHT)
        assertTrue(remaining in 1L..3_600_000L, "全局满时 remaining=$remaining")
        AiRetryThrottle.clearSession()
        assertTrue(AiRetryThrottle.canCallNow("fresh", AiRetryPolicyCategory.LIGHT))
        assertEquals(0L, AiRetryThrottle.remainingDelayMs("fresh", AiRetryPolicyCategory.LIGHT))
        assertEquals(0L, AiRetryThrottle.remainingDelayMs("g0", AiRetryPolicyCategory.LIGHT))
    }

    @Test
    fun pinnedCases() {
        AiRetryThrottle.clearSession()
        // LIGHT 30s、HEAVY 60s；跨类别隔离；空 chatId 也能当键。
        AiRetryThrottle.recordCall("c", AiRetryPolicyCategory.LIGHT)
        assertEquals(false, AiRetryThrottle.canCallNow("c", AiRetryPolicyCategory.LIGHT))
        assertTrue(AiRetryThrottle.canCallNow("c", AiRetryPolicyCategory.HEAVY))
        assertEquals(0L, AiRetryThrottle.remainingDelayMs("c", AiRetryPolicyCategory.HEAVY))
        assertTrue(AiRetryThrottle.remainingDelayMs("c", AiRetryPolicyCategory.LIGHT) in 1L..30_000L)
        AiRetryThrottle.recordCall("c", AiRetryPolicyCategory.HEAVY)
        assertTrue(AiRetryThrottle.remainingDelayMs("c", AiRetryPolicyCategory.HEAVY) in 1L..60_000L)
        assertTrue(AiRetryThrottle.canCallNow("other", AiRetryPolicyCategory.LIGHT))
        AiRetryThrottle.recordCall("", AiRetryPolicyCategory.LIGHT)
        assertEquals(false, AiRetryThrottle.canCallNow("", AiRetryPolicyCategory.LIGHT))
        assertTrue(AiRetryThrottle.canCallNow("", AiRetryPolicyCategory.HEAVY))
        AiRetryThrottle.clearSession()
        assertTrue(AiRetryThrottle.canCallNow("c", AiRetryPolicyCategory.LIGHT))
        assertEquals(0L, AiRetryThrottle.remainingDelayMs("c", AiRetryPolicyCategory.LIGHT))
    }

    @Test
    fun awaitBackoffWaitsOneInterval() = runTest {
        AiRetryThrottle.clearSession()
        val before = currentTime
        AiRetryThrottle.awaitBackoff("c", AiRetryPolicyCategory.LIGHT)
        assertEquals(before, currentTime, "清过会话后不应等待")
        AiRetryThrottle.recordCall("c", AiRetryPolicyCategory.LIGHT)
        AiRetryThrottle.awaitBackoff("c", AiRetryPolicyCategory.LIGHT)
        val waited = currentTime - before
        assertTrue(waited in 20_000L..30_000L, "记过一次后应虚拟等待约一个 LIGHT 间隔，实际等了 $waited ms")
        AiRetryThrottle.clearSession()
    }
}
