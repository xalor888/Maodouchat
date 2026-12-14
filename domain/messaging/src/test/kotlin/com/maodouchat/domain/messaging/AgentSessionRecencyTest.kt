package com.maodouchat.domain.messaging

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AgentSessionRecencyTest {

    private val now = 1_700_000_000_000L

    @Test
    fun `updates within one minute are just now`() {
        assertTrue(AgentSessionRecency.isJustNow(now, now))
        assertTrue(AgentSessionRecency.isJustNow(now - 59_999L, now))
    }

    @Test
    fun `one minute and older are not just now`() {
        assertFalse(AgentSessionRecency.isJustNow(now - 60_000L, now))
        assertFalse(AgentSessionRecency.isJustNow(now - 86_400_000L, now))
    }

    @Test
    fun `missing timestamps are not just now`() {
        assertFalse(AgentSessionRecency.isJustNow(0L, now))
        assertFalse(AgentSessionRecency.isJustNow(-1L, now))
    }

    @Test
    fun `clock skew into the future stays just now`() {
        assertTrue(AgentSessionRecency.isJustNow(now + 5_000L, now))
    }
}
