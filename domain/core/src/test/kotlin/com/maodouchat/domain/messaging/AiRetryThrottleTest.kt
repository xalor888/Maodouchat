package com.maodouchat.domain.messaging

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AiRetryThrottleTest {

    @BeforeTest
    fun resetBefore() {
        AiRetryThrottle.clearSession()
    }

    @AfterTest
    fun resetAfter() {
        AiRetryThrottle.clearSession()
    }

    @Test
    fun `light category expires exactly at 30 seconds`() {
        val base = 1_000_000L
        AiRetryThrottle.recordCallAt("chat-a", AiRetryPolicyCategory.LIGHT, base)

        assertFalse(AiRetryThrottle.canCallNowAt("chat-a", AiRetryPolicyCategory.LIGHT, base + 29_999L))
        assertEquals(1L, AiRetryThrottle.remainingDelayMsAt("chat-a", AiRetryPolicyCategory.LIGHT, base + 29_999L))

        assertTrue(AiRetryThrottle.canCallNowAt("chat-a", AiRetryPolicyCategory.LIGHT, base + 30_000L))
        assertEquals(0L, AiRetryThrottle.remainingDelayMsAt("chat-a", AiRetryPolicyCategory.LIGHT, base + 30_000L))
    }

    @Test
    fun `heavy category expires exactly at 60 seconds`() {
        val base = 1_000_000L
        AiRetryThrottle.recordCallAt("chat-a", AiRetryPolicyCategory.HEAVY, base)

        assertFalse(AiRetryThrottle.canCallNowAt("chat-a", AiRetryPolicyCategory.HEAVY, base + 59_999L))
        assertEquals(1L, AiRetryThrottle.remainingDelayMsAt("chat-a", AiRetryPolicyCategory.HEAVY, base + 59_999L))

        assertTrue(AiRetryThrottle.canCallNowAt("chat-a", AiRetryPolicyCategory.HEAVY, base + 60_000L))
        assertEquals(0L, AiRetryThrottle.remainingDelayMsAt("chat-a", AiRetryPolicyCategory.HEAVY, base + 60_000L))
    }

    @Test
    fun `global window evicts oldest entry strictly after 60 minutes`() {
        val base = 10_000_000L
        repeat(AiRetryThrottle.GLOBAL_WINDOW_SIZE) { index ->
            AiRetryThrottle.recordCallAt("chat-$index", AiRetryPolicyCategory.LIGHT, base)
        }

        val atBoundary = base + AiRetryThrottle.GLOBAL_WINDOW_MS
        assertFalse(AiRetryThrottle.canCallNowAt("fresh", AiRetryPolicyCategory.LIGHT, atBoundary))
        assertEquals(1L, AiRetryThrottle.remainingDelayMsAt("fresh", AiRetryPolicyCategory.LIGHT, atBoundary))

        val afterBoundary = atBoundary + 1L
        assertTrue(AiRetryThrottle.canCallNowAt("fresh", AiRetryPolicyCategory.LIGHT, afterBoundary))
        assertEquals(0L, AiRetryThrottle.remainingDelayMsAt("fresh", AiRetryPolicyCategory.LIGHT, afterBoundary))
    }

    @Test
    fun `global window partially evicts expired slots while keeping newer ones`() {
        val base = 10_000_000L
        val half = AiRetryThrottle.GLOBAL_WINDOW_SIZE / 2
        repeat(half) { index ->
            AiRetryThrottle.recordCallAt("old-$index", AiRetryPolicyCategory.LIGHT, base)
        }
        repeat(half) { index ->
            AiRetryThrottle.recordCallAt("new-$index", AiRetryPolicyCategory.LIGHT, base + 10_000L)
        }

        val afterOldExpired = base + AiRetryThrottle.GLOBAL_WINDOW_MS + 1L
        assertTrue(AiRetryThrottle.canCallNowAt("fresh", AiRetryPolicyCategory.LIGHT, afterOldExpired))
        repeat(half) { index ->
            AiRetryThrottle.recordCallAt("refill-$index", AiRetryPolicyCategory.LIGHT, afterOldExpired)
        }
        assertFalse(AiRetryThrottle.canCallNowAt("fresh", AiRetryPolicyCategory.LIGHT, afterOldExpired))
        assertEquals(9_999L, AiRetryThrottle.remainingDelayMsAt("fresh", AiRetryPolicyCategory.LIGHT, afterOldExpired))
    }

    @Test
    fun `recordCallAt prunes stale per-chat keys once tracked count exceeds threshold`() {
        val base = 10_000_000L
        val threshold = AiRetryThrottle.MAX_TRACKED_CHAT_KEYS
        repeat(threshold + 1) { index ->
            AiRetryThrottle.recordCallAt("stale-$index", AiRetryPolicyCategory.LIGHT, base)
        }
        assertEquals(threshold + 1, AiRetryThrottle.trackedChatKeyCount())

        val afterWindow = base + AiRetryThrottle.GLOBAL_WINDOW_MS + 1L
        AiRetryThrottle.recordCallAt("fresh", AiRetryPolicyCategory.LIGHT, afterWindow)
        assertEquals(1, AiRetryThrottle.trackedChatKeyCount())
        assertFalse(AiRetryThrottle.canCallNowAt("fresh", AiRetryPolicyCategory.LIGHT, afterWindow))
    }

    @Test
    fun `clearSession drops both per-chat entries and global slots`() {
        val base = 10_000_000L
        repeat(AiRetryThrottle.GLOBAL_WINDOW_SIZE) { index ->
            AiRetryThrottle.recordCallAt("chat-$index", AiRetryPolicyCategory.LIGHT, base)
        }
        assertEquals(AiRetryThrottle.GLOBAL_WINDOW_SIZE, AiRetryThrottle.trackedChatKeyCount())
        assertFalse(AiRetryThrottle.canCallNowAt("chat-0", AiRetryPolicyCategory.LIGHT, base))

        AiRetryThrottle.clearSession()
        assertEquals(0, AiRetryThrottle.trackedChatKeyCount())
        assertTrue(AiRetryThrottle.canCallNowAt("chat-0", AiRetryPolicyCategory.LIGHT, base))
        assertEquals(0L, AiRetryThrottle.remainingDelayMsAt("chat-0", AiRetryPolicyCategory.LIGHT, base))
    }
}
