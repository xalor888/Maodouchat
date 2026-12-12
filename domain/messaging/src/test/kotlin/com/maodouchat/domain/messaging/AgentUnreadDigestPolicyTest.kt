package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AgentUnreadDigestPolicyTest {

    @Test
    fun `budget and fan-out limits are pinned`() {
        assertEquals(12_000, AgentUnreadDigestPolicy.MAX_INPUT_CHARS)
        assertEquals(20, AgentUnreadDigestPolicy.MAX_CHATS)
        assertEquals(30, AgentUnreadDigestPolicy.MAX_MESSAGES_PER_CHAT)
        assertEquals(120, AgentUnreadDigestPolicy.MAX_TOTAL_MESSAGES)
        assertEquals(800, AgentUnreadDigestPolicy.MAX_MESSAGE_CHARS)
    }

    @Test
    fun `per chat limit never exceeds the cap`() {
        assertEquals(1, AgentUnreadDigestPolicy.perChatLimit(0))
        assertEquals(1, AgentUnreadDigestPolicy.perChatLimit(-3))
        assertEquals(1, AgentUnreadDigestPolicy.perChatLimit(1))
        assertEquals(30, AgentUnreadDigestPolicy.perChatLimit(30))
        assertEquals(30, AgentUnreadDigestPolicy.perChatLimit(9999))
    }

    @Test
    fun `transcript lines name the chat and sender`() {
        val line = AgentUnreadDigestPolicy.transcriptLine("产品群", "Alice", "18:00 前给结论")
        assertEquals("产品群/Alice: 18:00 前给结论", line)
        assertEquals(line.length + 1, AgentUnreadDigestPolicy.lineChars("产品群", "Alice", "18:00 前给结论"))
    }

    @Test
    fun `instruction asks for reply and time sensitive sections`() {
        val plain = AgentUnreadDigestPolicy.instruction(truncated = false)
        assertTrue(plain.contains("需要回复"))
        assertTrue(plain.contains("时间敏感"))
        assertTrue(plain.contains("不要编造"))
        assertTrue(!plain.contains("只覆盖最近一部分"))
    }

    @Test
    fun `truncated instruction tells the model coverage is partial`() {
        val truncated = AgentUnreadDigestPolicy.instruction(truncated = true)
        assertTrue(truncated.contains("只覆盖最近一部分"))
    }
}
