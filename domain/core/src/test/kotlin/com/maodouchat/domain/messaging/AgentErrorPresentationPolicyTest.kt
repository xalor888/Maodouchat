package com.maodouchat.domain.messaging

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AgentErrorPresentationPolicyTest {

    @Test
    fun `auth failures are classified`() {
        assertEquals(AgentErrorPresentationPolicy.Kind.AUTH, AgentErrorPresentationPolicy.classify("模型接口 401: invalid api key"))
        assertEquals(AgentErrorPresentationPolicy.Kind.AUTH, AgentErrorPresentationPolicy.classify("401 Unauthorized"))
    }

    @Test
    fun `rate limits are classified`() {
        assertEquals(AgentErrorPresentationPolicy.Kind.RATE_LIMITED, AgentErrorPresentationPolicy.classify("模型接口 429: rate limit exceeded"))
        assertEquals(AgentErrorPresentationPolicy.Kind.RATE_LIMITED, AgentErrorPresentationPolicy.classify("Too Many Requests"))
    }

    @Test
    fun `timeouts and network failures are classified`() {
        assertEquals(AgentErrorPresentationPolicy.Kind.TIMEOUT, AgentErrorPresentationPolicy.classify("request timed out"))
        assertEquals(AgentErrorPresentationPolicy.Kind.NETWORK, AgentErrorPresentationPolicy.classify("Unable to resolve host"))
    }

    @Test
    fun `server and upstream failures are classified`() {
        assertEquals(AgentErrorPresentationPolicy.Kind.SERVER, AgentErrorPresentationPolicy.classify("模型接口 500: boom"))
        assertEquals(AgentErrorPresentationPolicy.Kind.UPSTREAM, AgentErrorPresentationPolicy.classify("模型接口 400: bad request"))
        assertEquals(AgentErrorPresentationPolicy.Kind.SERVER, AgentErrorPresentationPolicy.classify("语音接口 503: unavailable"))
        assertEquals(AgentErrorPresentationPolicy.Kind.UNKNOWN, AgentErrorPresentationPolicy.classify("something odd"))
    }

    @Test
    fun `status-like digits inside a body do not change the category`() {
        assertEquals(
            AgentErrorPresentationPolicy.Kind.AUTH,
            AgentErrorPresentationPolicy.classify("模型接口 401: {\"error\":\"bad key\",\"request_id\":\"req_500\"}"),
        )
    }

    @Test
    fun `classification does not depend on raw body`() {
        val body = """{"error":{"message":"incorrect API key"},"request_id":"req_1"}"""
        assertEquals(
            AgentErrorPresentationPolicy.Kind.AUTH,
            AgentErrorPresentationPolicy.classify("模型接口 401: $body"),
        )
    }

    @Test
    fun `disabled and missing provider stay actionable`() {
        assertEquals(
            AgentErrorPresentationPolicy.Kind.DISABLED,
            AgentErrorPresentationPolicy.classify(AgentServiceMessagePolicy.AI_NOT_ENABLED),
        )
        assertEquals(
            AgentErrorPresentationPolicy.Kind.PROVIDER_MISSING,
            AgentErrorPresentationPolicy.classify(AgentServiceMessagePolicy.MISSING_PROVIDER),
        )
    }

    @Test
    fun `content length failures tell the user what to do`() {
        assertEquals(
            AgentErrorPresentationPolicy.Kind.CONTENT_TOO_LONG,
            AgentErrorPresentationPolicy.classify("模型接口 413: request too large"),
        )
        assertEquals(
            AgentErrorPresentationPolicy.Kind.CONTENT_TOO_LONG,
            AgentErrorPresentationPolicy.classify(
                """模型接口 400: {"error":{"code":"context_length_exceeded"}}"""
            ),
        )
        assertEquals(
            AgentErrorPresentationPolicy.Kind.CONTENT_TOO_LONG,
            AgentErrorPresentationPolicy.classify("This model's maximum context length is 128000 tokens"),
        )
    }

    @Test
    fun `quota exhaustion is not shown as a retryable rate limit`() {
        assertEquals(
            AgentErrorPresentationPolicy.Kind.QUOTA,
            AgentErrorPresentationPolicy.classify("模型接口 429: insufficient_quota"),
        )
        assertEquals(
            AgentErrorPresentationPolicy.Kind.QUOTA,
            AgentErrorPresentationPolicy.classify("402 Payment Required"),
        )
    }

    @Test
    fun `only configuration failures offer the settings action`() {
        listOf(
            AgentErrorPresentationPolicy.Kind.DISABLED,
            AgentErrorPresentationPolicy.Kind.PROVIDER_MISSING,
            AgentErrorPresentationPolicy.Kind.AUTH,
        ).forEach { kind ->
            assertEquals(true, AgentErrorPresentationPolicy.offersSettingsAction(kind))
        }
        listOf(
            AgentErrorPresentationPolicy.Kind.RATE_LIMITED,
            AgentErrorPresentationPolicy.Kind.TIMEOUT,
            AgentErrorPresentationPolicy.Kind.NETWORK,
            AgentErrorPresentationPolicy.Kind.SERVER,
            AgentErrorPresentationPolicy.Kind.UPSTREAM,
            AgentErrorPresentationPolicy.Kind.UNKNOWN,
        ).forEach { kind ->
            assertEquals(false, AgentErrorPresentationPolicy.offersSettingsAction(kind))
        }
    }
}
