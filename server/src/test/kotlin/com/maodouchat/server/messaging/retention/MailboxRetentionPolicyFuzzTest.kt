package com.maodouchat.server.messaging.retention

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MailboxRetentionPolicyFuzzTest {

    @Test
    fun `defaultsAreSevenThirtyOneDays`() {
        val policy = MailboxRetentionPolicy()
        assertEquals(7L * 24L * 60L * 60L * 1000L, policy.acknowledgedRetentionMs)
        assertEquals(30L * 24L * 60L * 60L * 1000L, policy.unacknowledgedRetentionMs)
        assertEquals(24L * 60L * 60L * 1000L, policy.retiredDeviceRetentionMs)
    }

    @Test
    fun `negativeRetentionRejectedZeroAllowed`() {
        assertFailsWith<IllegalArgumentException> {
            MailboxRetentionPolicy(acknowledgedRetentionMs = -1L)
        }
        assertFailsWith<IllegalArgumentException> {
            MailboxRetentionPolicy(unacknowledgedRetentionMs = -1L)
        }
        assertFailsWith<IllegalArgumentException> {
            MailboxRetentionPolicy(retiredDeviceRetentionMs = -1L)
        }
        assertFailsWith<IllegalArgumentException> {
            MailboxRetentionPolicy(acknowledgedRetentionMs = Long.MIN_VALUE)
        }
        // 0 是合法的立即过期策略。
        MailboxRetentionPolicy(0L, 0L, 0L)
    }

    @Test
    fun `purgeResultDeletedIsSum`() {
        val cases = listOf(
            Triple(0, 0, 0) to false,
            Triple(3, 2, 1) to false,
            Triple(500, 0, 0) to true,
            Triple(0, 2_000, 0) to true,
            Triple(10, 20, 30) to true,
        )
        for ((counts, hasMore) in cases) {
            val (a, u, d) = counts
            val result = MailboxRetentionPurgeResult(a, u, d, hasMore)
            assertEquals(a + u + d, result.deleted)
            assertEquals(hasMore, result.hasMore)
        }
        assertEquals(0, MailboxRetentionPurgeResult(0, 0, 0, false).deleted)
    }

    @Test
    fun `randomPoliciesAreConsistent`() {
        val random = Random(24503)
        repeat(200) {
            val ack = random.nextLong(0L, Long.MAX_VALUE)
            val unack = random.nextLong(0L, Long.MAX_VALUE)
            val retired = random.nextLong(0L, Long.MAX_VALUE)
            val policy = MailboxRetentionPolicy(ack, unack, retired)
            assertEquals(ack, policy.acknowledgedRetentionMs)
            assertEquals(unack, policy.unacknowledgedRetentionMs)
            assertEquals(retired, policy.retiredDeviceRetentionMs)
            // data class 语义：同值相等、copy 改一字段后不等。
            assertEquals(policy, MailboxRetentionPolicy(ack, unack, retired))
            assertTrue(policy != policy.copy(acknowledgedRetentionMs = ack + 1))
            val result = MailboxRetentionPurgeResult(
                random.nextInt(0, 500),
                random.nextInt(0, 500),
                random.nextInt(0, 500),
                random.nextBoolean(),
            )
            assertEquals(
                result.acknowledged + result.unacknowledged + result.deviceRetired,
                result.deleted,
            )
        }
    }
}
