package com.maodouchat.core.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// ---------- oracle ----------

// QUICK_DELAYS_MS 的独立转录（逐字抄自 MessageReminderPolicy.kt）。
private val QUICK_DELAYS_ORACLE216 = listOf(
    60_000L,
    300_000L,
    900_000L,
    1_800_000L,
    3_600_000L,
    7_200_000L,
    10_800_000L,
    14_400_000L,
    21_600_000L,
    43_200_000L,
    86_400_000L,
    172_800_000L,
    259_200_000L,
    604_800_000L,
)

private fun reminderOracleContains216a(delay: Long): Boolean =
    delay in QUICK_DELAYS_ORACLE216

private fun reminderProdContains216a(delay: Long): Boolean =
    delay in MessageReminderPolicy.QUICK_DELAYS_MS

// ---------- generators ----------

private val REMINDER_EDGE216 = listOf(
    -1L, 0L, 1L, 59_999L, 60_000L, 60_001L, 604_799_999L, 604_800_000L,
    604_800_001L, 2_591_999_999L, 2_592_000_000L, 2_592_000_001L,
    Long.MAX_VALUE, Long.MIN_VALUE,
)

private fun randomReminderDelay216a(r: Random): Long = when (r.nextInt(4)) {
    0 -> REMINDER_EDGE216[r.nextInt(REMINDER_EDGE216.size)]
    1 -> QUICK_DELAYS_ORACLE216[r.nextInt(QUICK_DELAYS_ORACLE216.size)] +
        r.nextLong(-2L, 3L)
    2 -> r.nextLong(0L, 2_592_000_001L)
    else -> r.nextLong()
}

// ---------- tests ----------

class MessageReminderPolicyFuzzTest {

    @Test
    fun randomCases() {
        val r = Random(216301)
        repeat(300) {
            val delay = randomReminderDelay216a(r)
            assertEquals(reminderOracleContains216a(delay), reminderProdContains216a(delay))
            val idx = r.nextInt(QUICK_DELAYS_ORACLE216.size)
            assertEquals(QUICK_DELAYS_ORACLE216[idx], MessageReminderPolicy.QUICK_DELAYS_MS[idx])
        }
        assertEquals(60_000L, MessageReminderPolicy.MIN_DELAY_MS)
        assertEquals(2_592_000_000L, MessageReminderPolicy.MAX_DELAY_MS)
    }

    @Test
    fun boundaryCases() {
        val r = Random(216302)
        repeat(200) {
            val delay = REMINDER_EDGE216[r.nextInt(REMINDER_EDGE216.size)]
            assertEquals(reminderOracleContains216a(delay), reminderProdContains216a(delay))
        }
        // 档位表严格递增、共 14 档、全部落在 [MIN, MAX] 内。
        val delays = MessageReminderPolicy.QUICK_DELAYS_MS
        assertEquals(14, delays.size)
        for (i in delays.indices) {
            assertEquals(QUICK_DELAYS_ORACLE216[i], delays[i])
            assertTrue(delays[i] in MessageReminderPolicy.MIN_DELAY_MS..MessageReminderPolicy.MAX_DELAY_MS)
            if (i > 0) assertTrue(delays[i] > delays[i - 1])
        }
        assertFalse(reminderProdContains216a(MessageReminderPolicy.MIN_DELAY_MS - 1))
        assertFalse(reminderProdContains216a(MessageReminderPolicy.MAX_DELAY_MS + 1))
    }

    @Test
    fun pinnedCases() {
        assertEquals(QUICK_DELAYS_ORACLE216, MessageReminderPolicy.QUICK_DELAYS_MS)
        assertEquals(60_000L, MessageReminderPolicy.MIN_DELAY_MS)
        assertEquals(30L * 24L * 60L * 60L * 1_000L, MessageReminderPolicy.MAX_DELAY_MS)
        // 每档 ±1 毫秒都不在表里（档位是孤立点）。
        for (d in QUICK_DELAYS_ORACLE216) {
            assertFalse(reminderProdContains216a(d - 1))
            assertTrue(reminderProdContains216a(d))
            assertFalse(reminderProdContains216a(d + 1))
        }
    }
}
