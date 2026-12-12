package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentToolCall
import com.maodouchat.domain.messaging.AgentToolHistoryRepair
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 历史回放修复：OpenAI / Anthropic / Responses 三协议都要求
 * `tool` 行必须紧跟在带同名 `tool_calls` 的 assistant 行之后，
 * 且每个 tool_call 都必须有对应结果。落盘丢了 toolCalls、结果行丢了
 * toolCallId、或按条数截断切断配对，都会让下一次请求 400。
 */
class AgentToolHistoryRepairTest {

    private fun call(id: String, name: String = "list_chats") =
        AgentToolCall(id = id, name = name, argumentsJson = "{}")

    @Test
    fun `orphan tool rows without a preceding assistant tool call are dropped`() {
        val history = listOf(
            AgentChatMessage(role = "user", content = "列出会话"),
            AgentChatMessage(role = "tool", content = "c1\tAlice", toolCallId = "c1", toolName = "list_chats"),
            AgentChatMessage(role = "assistant", content = "你有 1 个会话")
        )
        val repaired = AgentToolHistoryRepair.repair(history)
        assertEquals(listOf("user", "assistant"), repaired.map { it.role })
    }

    @Test
    fun `tool rows with a blank call id are dropped`() {
        val history = listOf(
            AgentChatMessage(
                role = "assistant",
                content = "",
                toolCalls = listOf(call("c1"))
            ),
            AgentChatMessage(role = "tool", content = "ok", toolName = "list_chats")
        )
        val repaired = AgentToolHistoryRepair.repair(history)
        val toolRow = repaired.single { it.role == "tool" }
        assertEquals("c1", toolRow.toolCallId)
        assertEquals(AgentToolHistoryRepair.MISSING_TOOL_RESULT, toolRow.content)
    }

    @Test
    fun `matched pair survives unchanged in order`() {
        val history = listOf(
            AgentChatMessage(role = "user", content = "列出会话"),
            AgentChatMessage(role = "assistant", content = "", toolCalls = listOf(call("c1"))),
            AgentChatMessage(role = "tool", content = "chats", toolCallId = "c1", toolName = "list_chats"),
            AgentChatMessage(role = "assistant", content = "完成")
        )
        assertEquals(history, AgentToolHistoryRepair.repair(history))
    }

    @Test
    fun `a tool call without a result gets a synthesized error row`() {
        val history = listOf(
            AgentChatMessage(role = "user", content = "列出会话"),
            AgentChatMessage(role = "assistant", content = "", toolCalls = listOf(call("c1"), call("c2"))),
            AgentChatMessage(role = "tool", content = "chats", toolCallId = "c1", toolName = "list_chats"),
            AgentChatMessage(role = "assistant", content = "完成")
        )
        val repaired = AgentToolHistoryRepair.repair(history)
        assertEquals(listOf("user", "assistant", "tool", "tool", "assistant"), repaired.map { it.role })
        assertEquals("c1", repaired[2].toolCallId)
        assertEquals("chats", repaired[2].content)
        assertEquals("c2", repaired[3].toolCallId)
        assertEquals(AgentToolHistoryRepair.MISSING_TOOL_RESULT, repaired[3].content)
        assertEquals("完成", repaired.last().content)
    }

    @Test
    fun `a trailing tool call without a result is closed at the end of history`() {
        val history = listOf(
            AgentChatMessage(role = "user", content = "列出会话"),
            AgentChatMessage(role = "assistant", content = "", toolCalls = listOf(call("c1")))
        )
        val repaired = AgentToolHistoryRepair.repair(history)
        assertEquals(listOf("user", "assistant", "tool"), repaired.map { it.role })
        assertEquals("c1", repaired.last().toolCallId)
    }

    @Test
    fun `duplicate and blank call ids are collapsed before pairing`() {
        val history = listOf(
            AgentChatMessage(
                role = "assistant",
                content = "",
                toolCalls = listOf(call("c1"), call("c1"), call(""))
            ),
            AgentChatMessage(role = "tool", content = "ok", toolCallId = "c1", toolName = "list_chats")
        )
        val repaired = AgentToolHistoryRepair.repair(history)
        assertEquals(listOf("c1"), repaired.first().toolCalls.map { it.id })
        assertEquals(1, repaired.count { it.role == "tool" })
    }

    @Test
    fun `an assistant row whose calls are all blank keeps no tool calls`() {
        val history = listOf(
            AgentChatMessage(role = "assistant", content = "hi", toolCalls = listOf(call(""))),
            AgentChatMessage(role = "tool", content = "x", toolCallId = "c9", toolName = "list_chats")
        )
        val repaired = AgentToolHistoryRepair.repair(history)
        assertEquals(listOf("assistant"), repaired.map { it.role })
        assertTrue(repaired.single().toolCalls.isEmpty())
        assertEquals("hi", repaired.single().content)
    }

    @Test
    fun `a tool row that matches a later assistant call is dropped`() {
        val history = listOf(
            AgentChatMessage(role = "tool", content = "early", toolCallId = "c1", toolName = "list_chats"),
            AgentChatMessage(role = "assistant", content = "", toolCalls = listOf(call("c1"))),
            AgentChatMessage(role = "tool", content = "late", toolCallId = "c1", toolName = "list_chats")
        )
        val repaired = AgentToolHistoryRepair.repair(history)
        assertEquals(listOf("assistant", "tool"), repaired.map { it.role })
        assertEquals("late", repaired.last().content)
    }

    @Test
    fun `a blank tool result is replaced with the missing result placeholder`() {
        val history = listOf(
            AgentChatMessage(role = "assistant", content = "", toolCalls = listOf(call("c1"))),
            AgentChatMessage(role = "tool", content = "", toolCallId = "c1", toolName = "list_chats")
        )
        val repaired = AgentToolHistoryRepair.repair(history)
        assertEquals(AgentToolHistoryRepair.MISSING_TOOL_RESULT, repaired.last().content)
    }
}
