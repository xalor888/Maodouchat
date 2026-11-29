package com.maodouchat.domain.messaging

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// ---------- oracle ----------

// 代际门的状态模型：一个从 0 起的计数器；next 与 invalidate 各 +1，isCurrent 只比相等。
private class GateModel218b {
    var generation: Long = 0L

    fun next(): Long {
        generation += 1
        return generation
    }

    fun invalidate() {
        generation += 1
    }

    fun isCurrent(token: Long): Boolean = generation == token
}

private fun gateProd218b(): AiRequestGenerationGate = AiRequestGenerationGate()

// ---------- generators ----------

private fun randomGateToken218b(r: Random, model: GateModel218b): Long = when (r.nextInt(5)) {
    0 -> model.generation
    1 -> model.generation + r.nextLong(-2L, 3L)
    2 -> 0L
    3 -> r.nextLong(-10L, 10L)
    else -> r.nextLong()
}

// ---------- tests ----------

class AiRequestGenerationGateFuzzTest {

    @Test
    fun randomCases() {
        val r = Random(218201)
        repeat(300) {
            val gate = gateProd218b()
            val model = GateModel218b()
            repeat(50) {
                when (r.nextInt(3)) {
                    0 -> assertEquals(model.next(), gate.next())
                    1 -> {
                        val stale = model.generation
                        model.invalidate()
                        gate.invalidate()
                        assertFalse(gate.isCurrent(stale))
                    }
                    else -> {
                        val token = randomGateToken218b(r, model)
                        assertEquals(model.isCurrent(token), gate.isCurrent(token))
                    }
                }
            }
            // 序列跑完：最新 token 恒为当前，旧 token 恒过期。
            assertTrue(gate.isCurrent(model.generation))
            assertFalse(gate.isCurrent(model.generation - 1))
        }
    }

    @Test
    fun boundaryCases() {
        val r = Random(218202)
        repeat(200) {
            val gate = gateProd218b()
            val model = GateModel218b()
            // 短序列：开头连续作废、中间取号、末尾再作废，token 取边界值。
            val invalidatesFirst = r.nextInt(0, 4)
            repeat(invalidatesFirst) {
                model.invalidate()
                gate.invalidate()
            }
            val token = model.next()
            assertEquals(token, gate.next())
            assertTrue(gate.isCurrent(token))
            assertFalse(gate.isCurrent(0L))
            assertFalse(gate.isCurrent(Long.MAX_VALUE))
            assertFalse(gate.isCurrent(Long.MIN_VALUE))
            assertFalse(gate.isCurrent(token + 1))
            model.invalidate()
            gate.invalidate()
            assertFalse(gate.isCurrent(token))
            assertEquals(model.generation, gate.next() - 1)
        }
        // 两个门互不干扰：各自的计数从 0 起独立走。
        val a = gateProd218b()
        val b = gateProd218b()
        assertEquals(1L, a.next())
        assertEquals(1L, b.next())
        a.invalidate()
        assertTrue(b.isCurrent(1L))
        assertFalse(a.isCurrent(1L))
        assertEquals(3L, a.next())
        assertEquals(2L, b.next())
    }

    @Test
    fun pinnedCases() {
        // 全新门：0 号 token 就是当前。
        val fresh = gateProd218b()
        assertTrue(fresh.isCurrent(0L))
        assertFalse(fresh.isCurrent(1L))
        assertFalse(fresh.isCurrent(-1L))
        // 取号严格 +1 递增，旧号立即过期。
        assertEquals(1L, fresh.next())
        assertTrue(fresh.isCurrent(1L))
        assertFalse(fresh.isCurrent(0L))
        assertEquals(2L, fresh.next())
        assertTrue(fresh.isCurrent(2L))
        assertFalse(fresh.isCurrent(1L))
        // 作废后旧号过期，下一号跳过作废掉的那个。
        fresh.invalidate()
        assertFalse(fresh.isCurrent(2L))
        assertEquals(4L, fresh.next())
        assertTrue(fresh.isCurrent(4L))
        // 开头先作废：作废本身把代际推到 1，第一个号从 2 起。
        val preInvalidated = gateProd218b()
        preInvalidated.invalidate()
        assertFalse(preInvalidated.isCurrent(0L))
        assertTrue(preInvalidated.isCurrent(1L))
        assertEquals(2L, preInvalidated.next())
        // 连续作废七次后，当前号是 8。
        val hammered = gateProd218b()
        repeat(7) { hammered.invalidate() }
        assertEquals(8L, hammered.next())
        assertTrue(hammered.isCurrent(8L))
    }
}
