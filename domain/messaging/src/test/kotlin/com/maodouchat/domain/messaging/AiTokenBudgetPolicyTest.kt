package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AiTokenBudgetPolicyTest {

    private fun user(text: String, id: Int = 0) = AgentChatMessage(role = "user", content = "$id:$text")

    @Test
    fun `CJK costs one token per char and ASCII is batched`() {
        assertEquals(4, AiTokenBudgetPolicy.estimateTokens("毛豆聊天"))
        assertEquals(2, AiTokenBudgetPolicy.estimateTokens("abcdefgh"))
    }

    @Test
    fun `system prompt is kept and the oldest history is dropped first`() {
        val messages = listOf(
            AgentChatMessage(role = "system", content = "系统"),
            user("a".repeat(400), 1),
            user("b".repeat(400), 2),
            user("c".repeat(400), 3),
        )
        val trimmed = AiTokenBudgetPolicy.trim(messages, maxPromptTokens = 220)
        assertEquals("system", trimmed.messages.first().role)
        assertEquals(1, trimmed.omittedMessages)
        assertEquals(3, trimmed.messages.size)
        assertTrue(trimmed.messages.last().content.startsWith("3:"))
        assertTrue(trimmed.promptTokens <= 220)
    }

    @Test
    fun `a single oversized message is truncated instead of sent whole`() {
        val big = user("x".repeat(40_000), 9)
        val trimmed = AiTokenBudgetPolicy.trim(listOf(big), maxPromptTokens = 500)
        assertEquals(1, trimmed.messages.size)
        assertTrue(trimmed.messages.single().content.length < 40_000)
        assertTrue(trimmed.messages.single().content.endsWith("…"))
    }

    @Test
    fun `trimming never leaves an orphan tool result`() {
        val messages = listOf(
            AgentChatMessage(role = "system", content = "系统"),
            AgentChatMessage(role = "assistant", content = "", toolCalls = listOf(AgentToolCall("c1", "list_chats", "{}"))),
            AgentChatMessage(role = "tool", content = "x".repeat(4_000), toolCallId = "c1", toolName = "list_chats"),
            user("最新一句", 2),
        )
        val trimmed = AiTokenBudgetPolicy.trim(messages, maxPromptTokens = 260)
        assertTrue(trimmed.messages.none { it.role == "tool" })
        assertEquals("system", trimmed.messages.first().role)
        assertTrue(trimmed.messages.last().content.startsWith("2:"))
    }

    @Test
    fun `tokens are shown compactly`() {
        assertEquals("987", AiTokenBudgetPolicy.compactTokens(987))
        assertEquals("999", AiTokenBudgetPolicy.compactTokens(999))
        assertEquals("1.2k", AiTokenBudgetPolicy.compactTokens(1_234))
        assertEquals("12k", AiTokenBudgetPolicy.compactTokens(12_000))
    }

    @Test
    fun `usage meter accumulates and resets`() {
        AiUsageMeter.reset()
        AiUsageMeter.onRequest(promptTokens = 900, omittedMessages = 2)
        AiUsageMeter.onRequest(promptTokens = 100, omittedMessages = 0)
        AiUsageMeter.onResponse(completionTokens = 30)
        val snapshot = AiUsageMeter.state.value
        assertEquals(2, snapshot.requests)
        assertEquals(1_000, snapshot.promptTokens)
        assertEquals(30, snapshot.completionTokens)
        assertEquals(1_030, snapshot.totalTokens)
        AiUsageMeter.reset()
        assertEquals(0, AiUsageMeter.state.value.requests)
    }
}
