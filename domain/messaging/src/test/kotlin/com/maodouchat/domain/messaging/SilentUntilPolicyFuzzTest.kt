// Fuzz / random-oracle tests for SilentUntilPolicy (checklist line 931,
// 233rd block). Test-only, zero production changes. Oracle is hand-written:
// deadline = now + hours * 3_600_000, active iff deadline is after now.
package com.maodouchat.domain.messaging

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private val HOURS_POOL_233C = longArrayOf(0, 1, 8, 24, 48, 168, 720)

class SilentUntilPolicyFuzzTest {

    @Test
    fun randomDeadlinesMatchOracle() {
        val r = Random(233301)
        repeat(300) {
            val now = r.nextLong(0, 1_700_000_000_000L)
            val hours = if (r.nextInt(4) == 0) HOURS_POOL_233C[r.nextInt(HOURS_POOL_233C.size)]
            else r.nextLong(0, 721)
            val deadline = SilentUntilPolicy.deadlineMillis(now, hours)
            assertEquals(now + hours * 3_600_000L, deadline, "now=$now hours=$hours")
            assertEquals(hours * 3_600_000L, deadline - now)
        }
    }

    @Test
    fun randomIsActiveMatchesComparison() {
        val r = Random(233302)
        repeat(300) {
            val now = r.nextLong(0, 1_700_000_000_000L)
            val deadline = now + r.nextLong(-10_000_000L, 100_000_000L)
            assertEquals(deadline > now, SilentUntilPolicy.isActive(deadline, now))
        }
    }

    @Test
    fun optionDeadlinesUseOptionHours() {
        val now = 1_000_000L
        assertEquals(listOf(1L, 8L, 24L), SilentUntilOption.entries.map { it.hours })
        for (option in SilentUntilOption.entries) {
            assertEquals(
                now + option.hours * 3_600_000L,
                SilentUntilPolicy.deadlineMillis(now, option.hours),
                option.name
            )
            assertTrue(SilentUntilPolicy.isActive(SilentUntilPolicy.deadlineMillis(now, option.hours), now))
        }
    }

    @Test
    fun pinnedDeadlines() {
        val now = 1_000_000L
        assertEquals(now, SilentUntilPolicy.deadlineMillis(now, 0))
        assertEquals(1_000_000L + 3_600_000L, SilentUntilPolicy.deadlineMillis(now, 1))
        assertEquals(1_000_000L + 8 * 3_600_000L, SilentUntilPolicy.deadlineMillis(now, 8))
        assertEquals(1_000_000L + 24 * 3_600_000L, SilentUntilPolicy.deadlineMillis(now, 24))
        assertFalse(SilentUntilPolicy.isActive(now, now))
        assertFalse(SilentUntilPolicy.isActive(now - 1, now))
        assertTrue(SilentUntilPolicy.isActive(now + 1, now))
    }
}
