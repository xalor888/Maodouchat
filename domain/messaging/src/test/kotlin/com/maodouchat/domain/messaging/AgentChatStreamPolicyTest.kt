package com.maodouchat.domain.messaging

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AgentChatStreamPolicyTest {

    @Test
    fun `streams when enabled with a delta sink`() {
        assertTrue(AgentChatStreamPolicy.shouldStream(true, true, null))
        assertTrue(AgentChatStreamPolicy.shouldStream(true, true, emptyList<Any>()))
    }

    @Test
    fun `no stream when the provider disables it`() {
        assertFalse(AgentChatStreamPolicy.shouldStream(false, true, null))
    }

    @Test
    fun `no stream without a delta sink`() {
        assertFalse(AgentChatStreamPolicy.shouldStream(true, false, null))
    }

    @Test
    fun `tools stream only on chat completions`() {
        val tools = listOf(mapOf("type" to "function"))
        assertFalse(AgentChatStreamPolicy.shouldStream(true, true, tools, LocalAiProtocol.OPENAI_RESPONSES))
        assertFalse(AgentChatStreamPolicy.shouldStream(true, true, tools, LocalAiProtocol.ANTHROPIC_MESSAGES))
        assertTrue(AgentChatStreamPolicy.shouldStream(true, true, tools, LocalAiProtocol.OPENAI_CHAT_COMPLETIONS))
    }
}
