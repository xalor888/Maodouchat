package com.maodouchat.domain.messaging

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OutboxGiveUpPolicyTest {

    private val hour = 60L * 60L * 1_000L

    @Test
    fun `attempt ceiling is eight and age ceiling is one day`() {
        assertEquals(8, OutboxGiveUpPolicy.MAX_SEND_ATTEMPTS)
        assertEquals(24L * hour, OutboxGiveUpPolicy.MAX_AGE_MS)
    }

    @Test
    fun `seventh failure still retries`() {
        assertFalse(OutboxGiveUpPolicy.shouldGiveUp(attempts = 7, createdAt = 0L, now = 0L))
    }

    @Test
    fun `eighth failure gives up`() {
        assertTrue(OutboxGiveUpPolicy.shouldGiveUp(attempts = 8, createdAt = 0L, now = 0L))
    }

    @Test
    fun `zero attempts with fresh row keeps retrying`() {
        assertFalse(OutboxGiveUpPolicy.shouldGiveUp(attempts = 0, createdAt = 1_000L, now = 2_000L))
    }

    @Test
    fun `just under one day still retries`() {
        val createdAt = 10_000L
        val now = createdAt + OutboxGiveUpPolicy.MAX_AGE_MS - 1L
        assertFalse(OutboxGiveUpPolicy.shouldGiveUp(attempts = 0, createdAt = createdAt, now = now))
    }

    @Test
    fun `exactly one day gives up`() {
        val createdAt = 10_000L
        val now = createdAt + OutboxGiveUpPolicy.MAX_AGE_MS
        assertTrue(OutboxGiveUpPolicy.shouldGiveUp(attempts = 0, createdAt = createdAt, now = now))
    }

    @Test
    fun `both conditions at once still gives up`() {
        assertTrue(
            OutboxGiveUpPolicy.shouldGiveUp(
                attempts = 8,
                createdAt = 0L,
                now = OutboxGiveUpPolicy.MAX_AGE_MS,
            ),
        )
    }

    @Test
    fun `clock rollback is not treated as age expiry`() {
        assertFalse(OutboxGiveUpPolicy.shouldGiveUp(attempts = 0, createdAt = 5_000L, now = 1_000L))
    }

    @Test
    fun `device coverage gap is never a give-up even past attempt and age ceilings`() {
        assertFalse(
            OutboxGiveUpPolicy.shouldGiveUp(
                attempts = OutboxGiveUpPolicy.MAX_SEND_ATTEMPTS,
                createdAt = 0L,
                now = 0L,
                errorCode = "DEVICE_COVERAGE_MISMATCH",
            ),
        )
        assertFalse(
            OutboxGiveUpPolicy.shouldGiveUp(
                attempts = 100,
                createdAt = 0L,
                now = OutboxGiveUpPolicy.MAX_AGE_MS * 2,
                errorCode = "DEVICE_COVERAGE_MISMATCH",
            ),
        )
    }

    @Test
    fun `unclassified error still gives up at eight attempts`() {
        assertTrue(
            OutboxGiveUpPolicy.shouldGiveUp(
                attempts = OutboxGiveUpPolicy.MAX_SEND_ATTEMPTS,
                createdAt = 0L,
                now = 0L,
                errorCode = "HTTP_503",
            ),
        )
    }

    @Test
    fun `transient failure never gives up on the attempt ceiling`() {
        assertFalse(
            OutboxGiveUpPolicy.shouldGiveUp(
                attempts = OutboxGiveUpPolicy.MAX_SEND_ATTEMPTS,
                createdAt = 0L,
                now = 0L,
                transientFailure = true,
            ),
            "断网是暂时性故障，第 8 次失败后消息必须留在 outbox 等网络恢复",
        )
    }

    @Test
    fun `transient failure past twenty attempts still retries`() {
        assertFalse(
            OutboxGiveUpPolicy.shouldGiveUp(
                attempts = 20,
                createdAt = 0L,
                now = 0L,
                transientFailure = true,
            ),
        )
    }

    @Test
    fun `transient failure still gives up after twenty four hours`() {
        assertTrue(
            OutboxGiveUpPolicy.shouldGiveUp(
                attempts = 20,
                createdAt = 0L,
                now = OutboxGiveUpPolicy.MAX_AGE_MS,
                transientFailure = true,
            ),
            "挂满 24 小时的消息即使一直断网也可以放弃",
        )
    }

    @Test
    fun `permanent failure gives up on the very first attempt`() {
        assertTrue(
            OutboxGiveUpPolicy.shouldGiveUp(
                attempts = 1,
                createdAt = 0L,
                now = 0L,
                permanentFailure = true,
            ),
        )
    }

    @Test
    fun `coverage gap at eight attempts keeps waiting even when marked transient`() {
        assertFalse(
            OutboxGiveUpPolicy.shouldGiveUp(
                attempts = OutboxGiveUpPolicy.MAX_SEND_ATTEMPTS,
                createdAt = 0L,
                now = 0L,
                errorCode = OutboxGiveUpPolicy.DEVICE_COVERAGE_MISMATCH,
                transientFailure = false,
            ),
            "#2395 回归：设备覆盖缺口仍必须保留 outbox 行并走 15 分钟长退避",
        )
    }

    @Test
    fun `permanent 4xx is still handed to the permanent-failure branch`() {
        assertFalse(
            OutboxGiveUpPolicy.isRecoverableCoverageGap("HTTP_403"),
        )
        assertTrue(
            OutboxFailurePolicy.isPermanentFailure(
                ApiException(kind = ApiFailureKind.HTTP, statusCode = 403),
            ),
        )
    }

    @Test
    fun `device wait is fifteen minutes`() {
        assertEquals(15L * 60L * 1_000L, OutboxGiveUpPolicy.DEVICE_WAIT_RETRY_MS)
    }

    @Test
    fun `device wait label threshold is the fast retry budget and named separately`() {
        assertEquals(
            OutboxGiveUpPolicy.MAX_SEND_ATTEMPTS,
            OutboxGiveUpPolicy.DEVICE_WAIT_DISPLAY_MIN_ATTEMPTS,
        )
    }

    @Test
    fun `waiting device error code is the server coverage mismatch`() {
        assertEquals(
            "DEVICE_COVERAGE_MISMATCH",
            OutboxGiveUpPolicy.RECOVERABLE_COVERAGE_MISMATCH,
        )
    }
}
