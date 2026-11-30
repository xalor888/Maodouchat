package com.maodouchat.domain.messaging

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
}
