package com.maodouchat.core.session

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// 单飞 token 刷新（清单 931 行 231 块）：TokenRefreshSingleFlight 此前零 FuzzTest 覆盖
//（手写 TokenRefreshSingleFlightTest 只有并发/失败不缓存/冷却过期 3 例；
//这里补随机调用序列 + 冷却边界 + Long 溢出边界）。oracle 按生产代码手写：
//Mutex 串行化后顺序调用等价于直接更新 lastSuccessAt，冷却判定是
//nowMillis - lastSuccessAt < successCooldownMillis（Long 减法自然回绕）。
class TokenRefreshSingleFlightFuzzTest {

    // 顺序调用的期望模型：与生产同一状态机，逐项核对结果与底层调用次数。
    private class Oracle231(private val cooldown: Long, private val script: List<Boolean>) {
        var lastSuccessAt: Long = Long.MIN_VALUE / 2
        var invocations: Int = 0
        private var scriptIndex: Int = 0

        fun refresh(nowMillis: Long): Boolean {
            if (nowMillis - lastSuccessAt < cooldown) return true
            val ok = script.getOrElse(scriptIndex++) { script.lastOrNull() ?: false }
            invocations++
            if (ok) lastSuccessAt = nowMillis
            return ok
        }
    }

    private fun randomCooldown231(random: Random): Long = when (random.nextInt(10)) {
        0 -> 0L
        1 -> 1L
        2 -> -1L
        3 -> 2L
        4 -> 999L
        5 -> 1_000L
        6 -> 10_000L
        7 -> Long.MAX_VALUE
        8 -> 1L shl 62
        else -> random.nextLong(0L, 100_000L)
    }

    private fun randomNow231(random: Random, base: Long): Long = when (random.nextInt(12)) {
        0 -> Long.MAX_VALUE
        1 -> Long.MIN_VALUE
        2 -> Long.MIN_VALUE / 2
        3 -> Long.MIN_VALUE / 2 + 1L
        4 -> Long.MIN_VALUE / 2 - 1L
        5 -> 0L
        6 -> base + random.nextLong(-100_000L, 100_001L)
        7 -> base - random.nextLong(0L, 100_001L)
        8 -> random.nextLong()
        9 -> 1L shl 62
        10 -> (1L shl 62) - 1L
        else -> base + random.nextLong(0L, 2_000L)
    }

    @Test
    fun `random refresh sequences match the cooldown oracle`() = runTest {
        val random = Random(0x231A)
        repeat(300) { case ->
            val cooldown = randomCooldown231(random)
            val base = listOf(0L, 1_700_000_000_000L, -100_000L, Long.MAX_VALUE - 1_000L)[random.nextInt(4)]
            val calls = 1 + random.nextInt(8)
            val script = List(calls) { random.nextBoolean() }
            val oracle = Oracle231(cooldown, script)
            var scriptIndex = 0
            val flight = TokenRefreshSingleFlight(
                onRefresh = { script.getOrElse(scriptIndex++) { script.last() } },
                successCooldownMillis = cooldown,
            )
            repeat(calls) { step ->
                val now = randomNow231(random, base)
                val want = oracle.refresh(now)
                val got = flight.refresh(nowMillis = now)
                assertEquals(want, got, "随机序列 #$case 冷却=$cooldown now=$now 第 $step 次")
                assertEquals(oracle.invocations, scriptIndex, "随机序列 #$case 底层调用次数")
            }
        }
    }

    @Test
    fun `boundary cooldown and overflow cases`() = runTest {
        // 冷却边界：diff == cooldown 时不再命中缓存，必须重新刷新。
        val flight1 = TokenRefreshSingleFlight(onRefresh = { true }, successCooldownMillis = 1_000L)
        assertTrue(flight1.refresh(nowMillis = 0L))
        assertTrue(flight1.refresh(nowMillis = 999L))
        assertTrue(flight1.refresh(nowMillis = 1_000L))
        assertTrue(flight1.refresh(nowMillis = 1_999L))
        assertTrue(flight1.refresh(nowMillis = 2_000L))

        // 冷却为 0：同一时刻重复调用每次都刷新；时钟回拨才命中缓存。
        var invocations2 = 0
        val flight2 = TokenRefreshSingleFlight(onRefresh = { invocations2++; true }, successCooldownMillis = 0L)
        assertTrue(flight2.refresh(nowMillis = 0L))
        assertTrue(flight2.refresh(nowMillis = 0L))
        assertEquals(2, invocations2)
        assertTrue(flight2.refresh(nowMillis = -1L))
        assertEquals(2, invocations2)

        // 冷却为负：diff < 负数只在时钟大幅回拨时成立。
        var invocations3 = 0
        val flight3 = TokenRefreshSingleFlight(onRefresh = { invocations3++; true }, successCooldownMillis = -5L)
        assertTrue(flight3.refresh(nowMillis = 0L))
        assertTrue(flight3.refresh(nowMillis = 0L))
        assertEquals(2, invocations3)
        assertTrue(flight3.refresh(nowMillis = -10L))
        assertEquals(2, invocations3)

        // 首次调用溢出：初始 lastSuccessAt 是 Long.MIN_VALUE / 2，极端 now 回绕成负差，直接命中缓存。
        var invocations4 = 0
        val flight4 = TokenRefreshSingleFlight(onRefresh = { invocations4++; true }, successCooldownMillis = 1_000L)
        assertTrue(flight4.refresh(nowMillis = Long.MAX_VALUE))
        assertTrue(flight4.refresh(nowMillis = Long.MIN_VALUE))
        assertTrue(flight4.refresh(nowMillis = Long.MIN_VALUE / 2 + 500L))
        assertEquals(0, invocations4)
        assertTrue(flight4.refresh(nowMillis = Long.MIN_VALUE / 2 + 1_000L))
        assertEquals(1, invocations4)

        // 冷却 Long.MAX_VALUE：只有 diff 恰好等于它时才刷新。
        var invocations5 = 0
        val flight5 = TokenRefreshSingleFlight(
            onRefresh = { invocations5++; true },
            successCooldownMillis = Long.MAX_VALUE,
        )
        assertTrue(flight5.refresh(nowMillis = 0L))
        assertEquals(0, invocations5)
        assertTrue(flight5.refresh(nowMillis = (1L shl 62) - 1L))
        assertEquals(1, invocations5)
        assertTrue(flight5.refresh(nowMillis = (1L shl 62) - 1L))
        assertEquals(1, invocations5)
    }

    @Test
    fun `failure is not cached and success moves the window`() = runTest {
        // 失败不缓存：同一时刻失败后立即重试会再次调用底层。
        var invocations = 0
        val script = listOf(false, true, false, true)
        val flight = TokenRefreshSingleFlight(
            onRefresh = { script[invocations++] },
            successCooldownMillis = 10_000L,
        )
        assertFalse(flight.refresh(nowMillis = 0L))
        assertTrue(flight.refresh(nowMillis = 0L))
        assertEquals(2, invocations)
        // 成功后窗口内不再调用；窗口外失败也不缓存。
        assertTrue(flight.refresh(nowMillis = 5_000L))
        assertEquals(2, invocations)
        assertFalse(flight.refresh(nowMillis = 10_000L))
        assertEquals(3, invocations)
        assertTrue(flight.refresh(nowMillis = 10_000L))
        assertEquals(4, invocations)
        // 成功后时钟回拨仍命中缓存。
        assertTrue(flight.refresh(nowMillis = 5_000L))
        assertEquals(4, invocations)
    }

    @Test
    fun `concurrent refresh runs the underlying call once`() = runBlocking {
        var invocations = 0
        val flight = TokenRefreshSingleFlight(
            onRefresh = {
                invocations++
                delay(50)
                true
            },
            successCooldownMillis = 10_000L,
        )
        val results = (1..5).map { async { flight.refresh() } }.awaitAll()
        assertEquals(1, invocations)
        assertEquals(List(5) { true }, results)
    }
}
