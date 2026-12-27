package com.maodouchat.domain.messaging

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.Test

class AiCostVisibilityPolicyTest {

    @Test
    fun `http 429 classifies as rate limited and maps to rate limit code`() {
        val signal = AiCostVisibilityPolicy.classifyHttpFailure(429, null, null, null)
        assertTrue(signal.isRateLimited)
        assertFalse(signal.isQuota)
        assertEquals(AiCostVisibilityPolicy.ERROR_RATE_LIMIT, AiCostVisibilityPolicy.mapToErrorCode(signal))
    }

    @Test
    fun `http 402 classifies as quota and maps to quota code`() {
        val signal = AiCostVisibilityPolicy.classifyHttpFailure(402, null, null, null)
        assertTrue(signal.isQuota)
        assertEquals(AiCostVisibilityPolicy.ERROR_QUOTA, AiCostVisibilityPolicy.mapToErrorCode(signal))
    }

    @Test
    fun `non limited failure maps to null code`() {
        val signal = AiCostVisibilityPolicy.classifyHttpFailure(500, null, null, null)
        assertFalse(signal.isRateLimited)
        assertNull(AiCostVisibilityPolicy.mapToErrorCode(signal))
    }

    @Test
    fun `default waits are quota 300 and rate limit 30`() {
        assertEquals(300L, AiCostVisibilityPolicy.waitSecondsFor(AiCostVisibilityPolicy.ERROR_QUOTA))
        assertEquals(30L, AiCostVisibilityPolicy.waitSecondsFor(AiCostVisibilityPolicy.ERROR_RATE_LIMIT))
        assertEquals(45L, AiCostVisibilityPolicy.waitSecondsFor(
            AiCostVisibilityPolicy.ERROR_RATE_LIMIT, serverRetryAfterSeconds = 45L))
    }

    @Test
    fun `error code suffix round trips through encode and base`() {
        assertEquals("RATE_LIMITED:45", AiCostVisibilityPolicy.encodeErrorCode(
            AiCostVisibilityPolicy.ERROR_RATE_LIMIT, 45L))
        assertEquals("RATE_LIMITED", AiCostVisibilityPolicy.baseErrorCode("RATE_LIMITED:45"))
    }

    @Test
    fun `streaming and cancelled hints mark possible billing`() {
        assertEquals(BillingHint.IN_FLIGHT_MAY_BILL,
            AiCostVisibilityPolicy.billingHintFor(null, isStreaming = true))
        assertEquals(BillingHint.CANCELLED_PARTIAL_MAY_BILL,
            AiCostVisibilityPolicy.billingHintFor(AiCostVisibilityPolicy.ERROR_CANCELLED))
    }

    @Test
    fun `display signal bundles code wait hint and retry warning`() {
        val signal = AiCostVisibilityPolicy.displaySignalFor(AiCostVisibilityPolicy.ERROR_QUOTA)
        assertEquals("QUOTA_EXCEEDED", signal.errorCode)
        assertEquals(300L, signal.waitSeconds)
        assertEquals(BillingHint.QUOTA_EXCEEDED, signal.hint)
        assertTrue(signal.warnRetryBills)
    }

    @Test
    fun `rate limit and quota text classification and retry clamping work`() {
        val quota = AiCostVisibilityPolicy.classifyHttpFailure(500, "err", "insufficient fund", 999_999L)
        assertTrue(quota.isQuota)
        assertTrue(quota.isRateLimited)
        assertEquals(86_400L, quota.retryAfterSeconds)

        val rateZh = AiCostVisibilityPolicy.classifyHttpFailure(400, null, "请求过于频繁", 0L)
        assertTrue(rateZh.isRateLimited)
        assertFalse(rateZh.isQuota)
        assertNull(rateZh.retryAfterSeconds)
    }

    @Test
    fun `error code codec handles quota suffixes clamping and non-limit bases`() {
        assertEquals("QUOTA_EXCEEDED:120", AiCostVisibilityPolicy.encodeErrorCode("quota_exceeded", 120L))
        assertEquals("TIMEOUT", AiCostVisibilityPolicy.encodeErrorCode("timeout", 30L))
        assertEquals(86_400L, AiCostVisibilityPolicy.embeddedRetryAfterSeconds("RATE_LIMITED:999999"))
        assertNull(AiCostVisibilityPolicy.embeddedRetryAfterSeconds("RATE_LIMITED:abc"))
        assertNull(AiCostVisibilityPolicy.embeddedRetryAfterSeconds("RATE_LIMITED:0"))
    }

    @Test
    fun `waitSecondsFor prioritizes server header then embedded then local remaining then default`() {
        assertEquals(
            15L,
            AiCostVisibilityPolicy.waitSecondsFor("RATE_LIMITED:45", serverRetryAfterSeconds = 15L, localRemainingMs = 9_001L),
        )
        assertEquals(
            45L,
            AiCostVisibilityPolicy.waitSecondsFor("RATE_LIMITED:45", serverRetryAfterSeconds = 0L, localRemainingMs = 9_001L),
        )
        assertEquals(
            10L,
            AiCostVisibilityPolicy.waitSecondsFor("RATE_LIMITED", localRemainingMs = 9_001L),
        )
        assertEquals(0L, AiCostVisibilityPolicy.waitSecondsFor("OTHER"))
    }

    @Test
    fun `billing hints and retry warning flags cover remaining categories`() {
        assertEquals(BillingHint.RATE_LIMITED_WAIT, AiCostVisibilityPolicy.billingHintFor("TOO_MANY_REQUESTS"))
        assertEquals(BillingHint.QUOTA_EXCEEDED, AiCostVisibilityPolicy.billingHintFor("BUDGET_HIT"))
        assertEquals(BillingHint.OUTCOME_UNKNOWN_MAY_BILL, AiCostVisibilityPolicy.billingHintFor("TIMEOUT"))
        assertEquals(BillingHint.SAFE_AUTO_RETRY, AiCostVisibilityPolicy.billingHintFor("NETWORK", hasScheduledAutoRetry = true))
        assertEquals(BillingHint.RETRY_MAY_BILL_AGAIN, AiCostVisibilityPolicy.billingHintFor("NETWORK", isFailed = true))
        assertEquals(BillingHint.NONE, AiCostVisibilityPolicy.billingHintFor(null))

        assertFalse(AiCostVisibilityPolicy.shouldWarnRetryBills(null))
        assertFalse(AiCostVisibilityPolicy.shouldWarnRetryBills("CONNECTION_NOT_ESTABLISHED"))
        assertTrue(AiCostVisibilityPolicy.shouldWarnRetryBills("RATE_LIMIT_BURST"))
        assertTrue(AiCostVisibilityPolicy.shouldWarnRetryBills("BUDGET_EXHAUSTED"))
        assertTrue(AiCostVisibilityPolicy.shouldWarnRetryBills("SERVER"))
    }
}
