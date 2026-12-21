package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AgentRetryPolicyTest {

    @Test
    fun `retries rate limit timeout server and network errors once`() {
        val samples = listOf(
            "模型接口 429: {\"error\":\"rate limit\"}",
            "timeout",
            "模型接口 503: service unavailable",
            "failed to connect: connection refused",
        )
        samples.forEach { message ->
            assertTrue(
                AgentRetryPolicy.shouldRetry(LocalAiCompletion.Error(message), completedAttempts = 1),
                message
            )
            assertFalse(
                AgentRetryPolicy.shouldRetry(LocalAiCompletion.Error(message), completedAttempts = 2),
                "只允许单次重试: $message"
            )
        }
    }

    @Test
    fun `does not retry auth text or blank responses`() {
        assertFalse(AgentRetryPolicy.shouldRetry(LocalAiCompletion.Error("模型接口 401: invalid api key"), 1))
        assertFalse(AgentRetryPolicy.shouldRetry(LocalAiCompletion.Error("模型接口 400: bad request"), 1))
        assertFalse(AgentRetryPolicy.shouldRetry(LocalAiCompletion.Error(""), 1))
        assertFalse(AgentRetryPolicy.shouldRetry(LocalAiCompletion.Text("ok"), 1))
        assertFalse(AgentRetryPolicy.shouldRetry(LocalAiCompletion.Tools(emptyList(), ""), 1))
    }

    @Test
    fun `backoff doubles and is capped`() {
        assertEquals(800, AgentRetryPolicy.backoffMs(1))
        assertEquals(1_600, AgentRetryPolicy.backoffMs(2))
        assertEquals(3_200, AgentRetryPolicy.backoffMs(3))
        assertEquals(8_000, AgentRetryPolicy.backoffMs(10))
    }
}
