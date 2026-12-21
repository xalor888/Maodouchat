package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentToolCall
import com.maodouchat.domain.messaging.AgentTurnMessages
import com.maodouchat.domain.messaging.LocalAiProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 历史窗口按条数截断时不能切断 `assistant(tool_calls)` + `tool` 的配对：
 * 截断后若窗口以孤立 tool 行开头，三协议都会 400。
 */
class AgentTurnMessagesPairingTest {

    private fun provider(limit: Int) = LocalAiProvider(
        id = "p", name = "n", baseUrl = "https://example.invalid",
        apiKey = "k", model = "m", historyMessageLimit = limit
    )

    @Test
    fun `window starting on a tool row drops the orphan result`() {
        val history = listOf(
            AgentChatMessage(role = "user", content = "u0"),
            AgentChatMessage(
                role = "assistant",
                content = "",
                toolCalls = listOf(AgentToolCall("c1", "list_chats", "{}"))
            ),
            AgentChatMessage(role = "tool", content = "chats", toolCallId = "c1", toolName = "list_chats"),
            AgentChatMessage(role = "assistant", content = "a1"),
            AgentChatMessage(role = "user", content = "u2"),
            AgentChatMessage(role = "assistant", content = "a2")
        )
        // limit clamps to 4 → the window is [tool, assistant, user, assistant], which starts on an orphan.
        val working = AgentTurnMessages.base(provider(4), history, "next", null)
        val roles = working.drop(1).map { it.role }
        assertEquals(listOf("assistant", "user", "assistant", "user"), roles)
        assertTrue(working.none { it.role == "tool" })
    }

    @Test
    fun `window keeps a complete pair intact`() {
        val history = listOf(
            AgentChatMessage(role = "user", content = "u0"),
            AgentChatMessage(
                role = "assistant",
                content = "",
                toolCalls = listOf(AgentToolCall("c1", "list_chats", "{}"))
            ),
            AgentChatMessage(role = "tool", content = "chats", toolCallId = "c1", toolName = "list_chats")
        )
        val working = AgentTurnMessages.base(provider(4), history, "next", null)
        assertEquals(
            listOf("user", "assistant", "tool", "user"),
            working.drop(1).map { it.role }
        )
    }

    @Test
    fun `history window never exceeds the configured limit after repair`() {
        val history = listOf(
            AgentChatMessage(role = "user", content = "u0"),
            AgentChatMessage(
                role = "assistant",
                content = "",
                toolCalls = listOf(AgentToolCall("c1", "list_chats", "{}"))
            ),
            AgentChatMessage(role = "tool", content = "chats", toolCallId = "c1", toolName = "list_chats"),
            AgentChatMessage(role = "assistant", content = "a1"),
            AgentChatMessage(role = "user", content = "u2"),
            AgentChatMessage(role = "assistant", content = "a2"),
            AgentChatMessage(role = "user", content = "u3")
        )
        val working = AgentTurnMessages.base(provider(4), history, "next", null)
        assertTrue(working.size <= 1 + 4 + 1, "历史窗口不得超过上限，实际=${working.size - 2}")
        assertTrue(working.drop(1).dropLast(1).none { it.role == "tool" })
    }

    @Test
    fun `assistant tool call at the window edge gets its result synthesized`() {
        val history = listOf(
            AgentChatMessage(role = "user", content = "u0"),
            AgentChatMessage(role = "assistant", content = "a0"),
            AgentChatMessage(
                role = "assistant",
                content = "",
                toolCalls = listOf(AgentToolCall("c1", "list_chats", "{}"))
            )
        )
        val working = AgentTurnMessages.base(provider(4), history, "next", null)
        assertEquals(
            listOf("user", "assistant", "assistant", "tool", "user"),
            working.drop(1).map { it.role }
        )
        assertEquals("c1", working[4].toolCallId)
    }
}
