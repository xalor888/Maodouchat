// Fuzz / random-oracle tests for DndWindowPolicy (checklist line 931,
// 233rd block). Test-only, zero production changes. Oracle is hand-written
// as a when-clamp, not a call to coerceIn, so a wrong bound still fails.
package com.maodouchat.domain.messaging

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private fun clampMinuteOracle233b(v: Int): Int = when {
    v < 0 -> 0
    v > 1439 -> 1439
    else -> v
}

private fun clampHourOracle233b(v: Int): Int = when {
    v < 0 -> 0
    v > 23 -> 23
    else -> v
}

private val MINUTE_POOL_233B = intArrayOf(
    Int.MIN_VALUE, -5000, -1440, -1, 0, 1, 59, 60, 719, 720, 1438, 1439, 1440, 2000, 5000, Int.MAX_VALUE
)

private val HOUR_POOL_233B = intArrayOf(
    Int.MIN_VALUE, -100, -1, 0, 1, 11, 12, 22, 23, 24, 100, Int.MAX_VALUE
)

class DndWindowPolicyFuzzTest {

    @Test
    fun randomMinutesClampToDay() {
        val r = Random(233201)
        repeat(300) {
            val v = if (r.nextInt(4) == 0) MINUTE_POOL_233B[r.nextInt(MINUTE_POOL_233B.size)]
            else r.nextInt(-5000, 5001)
            val clamped = DndWindowPolicy.clampMinuteOfDay(v)
            assertEquals(clampMinuteOracle233b(v), clamped, "minute=$v")
            assertTrue(clamped in 0..1439)
        }
    }

    @Test
    fun randomHoursClampToDay() {
        val r = Random(233202)
        repeat(300) {
            val v = if (r.nextInt(4) == 0) HOUR_POOL_233B[r.nextInt(HOUR_POOL_233B.size)]
            else r.nextInt(-100, 101)
            val clamped = DndWindowPolicy.clampHourOfDay(v)
            assertEquals(clampHourOracle233b(v), clamped, "hour=$v")
            assertTrue(clamped in 0..23)
        }
    }

    @Test
    fun randomWindowsClampPairwise() {
        val r = Random(233203)
        repeat(200) {
            val start = r.nextInt(-2000, 3001)
            val end = r.nextInt(-2000, 3001)
            val (s, e) = DndWindowPolicy.clampWindow(start, end)
            assertEquals(clampMinuteOracle233b(start), s, "start=$start")
            assertEquals(clampMinuteOracle233b(end), e, "end=$end")
        }
    }

    @Test
    fun pinnedWindowBoundaries() {
        assertEquals(0 to 1439, DndWindowPolicy.clampWindow(0, 1439))
        assertEquals(0 to 1439, DndWindowPolicy.clampWindow(-5, 2000))
        assertEquals(60 to 120, DndWindowPolicy.clampWindow(60, 120))
        assertEquals(1439 to 0, DndWindowPolicy.clampWindow(1440, -1))
        assertEquals(0, DndWindowPolicy.clampMinuteOfDay(Int.MIN_VALUE))
        assertEquals(1439, DndWindowPolicy.clampMinuteOfDay(Int.MAX_VALUE))
        assertEquals(0, DndWindowPolicy.clampHourOfDay(Int.MIN_VALUE))
        assertEquals(23, DndWindowPolicy.clampHourOfDay(Int.MAX_VALUE))
    }
}
