// Fuzz / random-oracle tests for WebSocketSessionGate (checklist line 931, 220th block).
// Test-only, zero production changes. Oracle is a hand-written generation counter.
package com.maodouchat.core.realtime

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// ---------- oracle ----------

// 生产侧就是一个 AtomicLong 代号：nextSession/invalidate 各 +1，current 取值，
// isCurrent 当且仅当入参与当前代号相等。
private class GateModel220 {
    var gen = 0L

    fun nextSession(): Long {
        gen += 1
        return gen
    }

    fun invalidate() {
        gen += 1
    }
}

// ---------- tests ----------

class WebSocketSessionGateFuzzTest {

    @Test
    fun randomOpSequences() {
        val r = Random(220302)
        repeat(200) {
            val gate = WebSocketSessionGate()
            val m = GateModel220()
            repeat(r.nextInt(1, 41)) {
                if (r.nextBoolean()) {
                    assertEquals(m.nextSession(), gate.nextSession())
                } else {
                    m.invalidate()
                    gate.invalidate()
                }
                assertEquals(m.gen, gate.current())
            }
        }
    }

    @Test
    fun randomCurrentProbes() {
        val r = Random(220303)
        repeat(200) {
            val gate = WebSocketSessionGate()
            val m = GateModel220()
            repeat(r.nextInt(1, 21)) {
                if (r.nextBoolean()) {
                    assertEquals(m.nextSession(), gate.nextSession())
                } else {
                    m.invalidate()
                    gate.invalidate()
                }
            }
            assertEquals(m.gen, gate.current())
            repeat(20) {
                val probe = when (r.nextInt(4)) {
                    0 -> m.gen + r.nextInt(-3, 4)
                    1 -> r.nextLong()
                    2 -> 0L
                    else -> if (r.nextBoolean()) Long.MAX_VALUE else Long.MIN_VALUE
                }
                assertEquals(probe == m.gen, gate.isCurrent(probe))
            }
        }
    }

    @Test
    fun monotonicSessions() {
        val gate = WebSocketSessionGate()
        var expected = 0L
        repeat(500) {
            expected += 1
            assertEquals(expected, gate.nextSession())
            assertEquals(expected, gate.current())
            assertTrue(gate.isCurrent(expected))
            assertFalse(gate.isCurrent(expected - 1))
        }
        repeat(50) {
            expected += 1
            gate.invalidate()
            assertEquals(expected, gate.current())
            assertTrue(gate.isCurrent(expected))
            assertFalse(gate.isCurrent(expected - 1))
        }
    }
}
