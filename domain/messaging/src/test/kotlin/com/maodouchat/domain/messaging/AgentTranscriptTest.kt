package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentToolCall
import com.maodouchat.domain.messaging.AgentTranscript
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AgentTranscriptTest {

    @Test
    fun `tool request then result forms a replayable pair`() {
        val messages = mutableListOf(AgentChatMessage(role = "user", content = "列出会话"))
        val call = AgentToolCall("c1", "list_chats", "{}")
        assertTrue(AgentTranscript.toolRequested(messages, call))
        assertTrue(AgentTranscript.toolFinished(messages, "list_chats", "chats", "c1", "{}"))
        assertEquals(listOf("user", "assistant", "tool"), messages.map { it.role })
        assertEquals(listOf(call), messages[1].toolCalls)
        assertEquals("c1", messages[2].toolCallId)
    }

    @Test
    fun `result without a prior request synthesizes the assistant row`() {
        val messages = mutableListOf(AgentChatMessage(role = "user", content = "列出会话"))
        AgentTranscript.toolFinished(messages, "list_chats", "chats", "c1", """{"a":1}""")
        assertEquals(listOf("user", "assistant", "tool"), messages.map { it.role })
        assertEquals("""{"a":1}""", messages[1].toolCalls.single().argumentsJson)
    }

    @Test
    fun `duplicate request for the same call id is ignored`() {
        val messages = mutableListOf<AgentChatMessage>()
        val call = AgentToolCall("c1", "list_chats", "{}")
        assertTrue(AgentTranscript.toolRequested(messages, call))
        assertFalse(AgentTranscript.toolRequested(messages, call))
        assertEquals(1, messages.size)
    }

    @Test
    fun `duplicate result replaces in place instead of appending`() {
        val messages = mutableListOf(AgentChatMessage(role = "user", content = "u"))
        AgentTranscript.toolFinished(messages, "list_chats", "first", "c1", "{}")
        AgentTranscript.toolFinished(messages, "list_chats", "second", "c1", "{}")
        assertEquals(listOf("user", "assistant", "tool"), messages.map { it.role })
        assertEquals("second", messages.last().content)
    }

    @Test
    fun `blank call id records a bare result row`() {
        val messages = mutableListOf<AgentChatMessage>()
        assertTrue(AgentTranscript.toolFinished(messages, "list_chats", "x", "", "{}"))
        assertEquals(listOf("tool"), messages.map { it.role })
        assertEquals(null, messages.single().toolCallId)
    }

    @Test
    fun `blank call id request is rejected`() {
        val messages = mutableListOf<AgentChatMessage>()
        assertFalse(AgentTranscript.toolRequested(messages, AgentToolCall("", "x", "{}")))
        assertTrue(messages.isEmpty())
    }

    @Test
    fun `rejected call is recorded as a paired result`() {
        val messages = mutableListOf<AgentChatMessage>()
        val call = AgentToolCall("c1", "send_text_message", """{"chatId":"x"}""")
        AgentTranscript.toolRejected(messages, call, "用户拒绝了 send_text_message")
        assertEquals(listOf("assistant", "tool"), messages.map { it.role })
        assertEquals("用户拒绝了 send_text_message", messages.last().content)
        assertEquals("c1", messages.last().toolCallId)
    }

    @Test
    fun `transcript survives encode and replay repair unchanged`() {
        val messages = mutableListOf(AgentChatMessage(role = "user", content = "列出会话"))
        AgentTranscript.toolFinished(messages, "list_chats", "chats", "c1", "{}")
        val session = AgentSession(id = "s", title = "t", createdAt = 0L, messages = messages)
        val decoded = AgentSessionCodec.parseSessions(AgentSessionCodec.encodeSessions(listOf(session)))
            .single().messages
        assertEquals(messages, decoded)
        assertEquals(messages, AgentToolHistoryRepair.repair(decoded))
    }
}
