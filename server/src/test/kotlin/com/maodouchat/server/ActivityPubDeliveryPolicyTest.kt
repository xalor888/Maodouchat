package com.maodouchat.server

import com.maodouchat.server.plugins.ActivityPubDeliveryPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ActivityPubDeliveryPolicyTest {

    private val now = 1_700_000_000_000L

    @Test
    fun `first failure schedules retry after base delay`() {
        val decision = assertIs<ActivityPubDeliveryPolicy.Decision.Retry>(
            ActivityPubDeliveryPolicy.nextDecision(attemptsSoFar = 1, nowMs = now),
        )
        assertEquals(2, decision.attemptNumber)
        assertEquals(ActivityPubDeliveryPolicy.BASE_DELAY_MS, decision.delayMs)
        assertEquals(now + ActivityPubDeliveryPolicy.BASE_DELAY_MS, decision.nextAttemptAtMs)
    }

    @Test
    fun `delays grow exponentially`() {
        val d2 = assertIs<ActivityPubDeliveryPolicy.Decision.Retry>(ActivityPubDeliveryPolicy.nextDecision(2, now))
        val d3 = assertIs<ActivityPubDeliveryPolicy.Decision.Retry>(ActivityPubDeliveryPolicy.nextDecision(3, now))
        assertEquals(60_000L, d2.delayMs)
        assertEquals(120_000L, d3.delayMs)
    }

    @Test
    fun `delay is capped so late retries never become effectively infinite`() {
        val capped = assertIs<ActivityPubDeliveryPolicy.Decision.Retry>(ActivityPubDeliveryPolicy.nextDecision(8, now))
        assertEquals(ActivityPubDeliveryPolicy.MAX_DELAY_MS, capped.delayMs)
        // 第 7 次仍在指数区间内（1.92M ms < 1h），第 8 次才触顶
        val below = assertIs<ActivityPubDeliveryPolicy.Decision.Retry>(ActivityPubDeliveryPolicy.nextDecision(7, now))
        assertEquals(1_920_000L, below.delayMs)
    }

    @Test
    fun `gives up after the configured number of attempts`() {
        val giveUp = assertIs<ActivityPubDeliveryPolicy.Decision.GiveUp>(
            ActivityPubDeliveryPolicy.nextDecision(ActivityPubDeliveryPolicy.MAX_ATTEMPTS, now),
        )
        assertEquals(ActivityPubDeliveryPolicy.Reason.ATTEMPTS_EXHAUSTED, giveUp.reason)
        assertIs<ActivityPubDeliveryPolicy.Decision.GiveUp>(
            ActivityPubDeliveryPolicy.nextDecision(ActivityPubDeliveryPolicy.MAX_ATTEMPTS + 5, now),
        )
    }

    @Test
    fun `jitter shifts the delay but is clamped to ten percent`() {
        val plus = assertIs<ActivityPubDeliveryPolicy.Decision.Retry>(ActivityPubDeliveryPolicy.nextDecision(1, now, jitter = 0.1))
        val minus = assertIs<ActivityPubDeliveryPolicy.Decision.Retry>(ActivityPubDeliveryPolicy.nextDecision(1, now, jitter = -0.1))
        val excessive = assertIs<ActivityPubDeliveryPolicy.Decision.Retry>(
            ActivityPubDeliveryPolicy.nextDecision(1, now, jitter = 5.0),
        )

        assertEquals(33_000L, plus.delayMs)
        assertEquals(27_000L, minus.delayMs)
        assertEquals(plus.delayMs, excessive.delayMs, "抖动必须被夹紧，否则可被用来制造超长延迟")
    }

    @Test
    fun `zero attempts means immediate first delivery`() {
        val decision = assertIs<ActivityPubDeliveryPolicy.Decision.Retry>(ActivityPubDeliveryPolicy.nextDecision(0, now))
        assertEquals(0L, decision.delayMs)
        assertEquals(1, decision.attemptNumber)
    }
}
