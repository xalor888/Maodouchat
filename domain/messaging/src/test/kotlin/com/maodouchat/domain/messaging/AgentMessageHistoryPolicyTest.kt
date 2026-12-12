package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertEquals

class AgentMessageHistoryPolicyTest {

    private fun msg(
        role: String,
        content: String,
        toolCallId: String? = null,
        toolCalls: List<AgentToolCall> = emptyList()
    ) = AgentChatMessage(role = role, content = content, toolCallId = toolCallId, toolCalls = toolCalls)

    @Test
    fun `orphan tool result without id is dropped`() {
        val history = listOf(
            msg("user", "列出会话"),
            msg("tool", "3 个会话"),
            msg("assistant", "你有 3 个会话"),
            msg("user", "谢谢")
        )

        val cleaned = AgentMessageHistoryPolicy.withoutOrphanToolResults(history)

        assertEquals(listOf("user", "assistant", "user"), cleaned.map { it.role })
    }

    @Test
    fun `tool result keeps its id only when the previous assistant declared it`() {
        val history = listOf(
            msg("user", "列出会话"),
            msg("assistant", "", toolCalls = listOf(AgentToolCall("call_1", "list_chats", "{}"))),
            msg("tool", "3 个会话", toolCallId = "call_1"),
            msg("assistant", "你有 3 个会话")
        )

        val cleaned = AgentMessageHistoryPolicy.withoutOrphanToolResults(history)

        assertEquals(listOf("user", "assistant", "tool", "assistant"), cleaned.map { it.role })
        assertEquals("call_1", cleaned[2].toolCallId)
    }

    @Test
    fun `tool result with an id from an older turn is still orphan`() {
        val history = listOf(
            msg("user", "列出会话"),
            msg("assistant", "", toolCalls = listOf(AgentToolCall("call_1", "list_chats", "{}"))),
            msg("tool", "3 个会话", toolCallId = "call_1"),
            msg("assistant", "你有 3 个会话"),
            msg("user", "再列一次"),
            // 落库历史里的回执：id 可能还在，但上一轮 assistant tool_calls 没落库。
            msg("tool", "3 个会话", toolCallId = "call_1")
        )

        val cleaned = AgentMessageHistoryPolicy.withoutOrphanToolResults(history)

        assertEquals(listOf("user", "assistant", "tool", "assistant", "user"), cleaned.map { it.role })
    }

    @Test
    fun `multiple tool results answered in one round all survive`() {
        val history = listOf(
            msg("user", "查两件事"),
            msg(
                "assistant",
                "",
                toolCalls = listOf(
                    AgentToolCall("call_1", "list_chats", "{}"),
                    AgentToolCall("call_2", "list_todos", "{}")
                )
            ),
            msg("tool", "会话列表", toolCallId = "call_1"),
            msg("tool", "待办列表", toolCallId = "call_2"),
            msg("assistant", "都查到了")
        )

        val cleaned = AgentMessageHistoryPolicy.withoutOrphanToolResults(history)

        assertEquals(listOf("user", "assistant", "tool", "tool", "assistant"), cleaned.map { it.role })
    }

    @Test
    fun `non-tool history is returned unchanged`() {
        val history = listOf(
            msg("system", "sys"),
            msg("user", "hi"),
            msg("assistant", "hello")
        )

        assertEquals(history, AgentMessageHistoryPolicy.withoutOrphanToolResults(history))
    }
}
