package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 停止生成后再发一句，历史里会留下上一轮已经落库的 tool 回执。
 * OpenAI 兼容协议要求 `role=tool` 必须紧跟带同 id `tool_calls` 的 assistant，
 * 没有配对的 tool 消息会被上游 400 拒掉，整轮直接失败。
 */
class AgentTurnHistorySanitizeTest {

    private val provider = LocalAiProvider(
        id = "p",
        name = "t",
        baseUrl = "https://example.test/v1",
        apiKey = "k",
        model = "m"
    )

    @Test
    fun `orphan tool receipt from an interrupted turn is not sent upstream`() {
        val history = listOf(
            AgentChatMessage(role = "user", content = "帮我找一下 Alice 的消息"),
            AgentChatMessage(
                role = "tool",
                content = "m1\tAlice\thi",
                toolCallId = "call-1",
                toolName = "search_messages"
            ),
            AgentChatMessage(role = "user", content = "再总结一下")
        )

        val working = AgentTurnMessages.base(provider, history, "换个问题", null)

        assertEquals(
            listOf("system", "user", "user", "user"),
            working.map { it.role }
        )
        assertTrue(working.none { it.content == "m1\tAlice\thi" })
    }

    @Test
    fun `paired assistant tool call and result survive sanitizing`() {
        val call = AgentToolCall("call-1", "search_messages", """{"query":"Alice"}""")
        val history = listOf(
            AgentChatMessage(role = "user", content = "找 Alice"),
            AgentChatMessage(role = "assistant", content = "", toolCalls = listOf(call)),
            AgentChatMessage(
                role = "tool",
                content = "m1\tAlice\thi",
                toolCallId = call.id,
                toolName = call.name
            )
        )

        val working = AgentTurnMessages.base(provider, history, "继续", null)

        assertEquals(
            listOf("system", "user", "assistant", "tool", "user"),
            working.map { it.role }
        )
    }

    @Test
    fun `assistant tool call without any result is dropped`() {
        val call = AgentToolCall("call-1", "search_messages", """{"query":"Alice"}""")
        val history = listOf(
            AgentChatMessage(role = "user", content = "找 Alice"),
            AgentChatMessage(role = "assistant", content = "", toolCalls = listOf(call))
        )

        val working = AgentTurnMessages.base(provider, history, "继续", null)

        // 合流后统一走 AgentToolHistoryRepair：缺失结果补占位行（保留上下文），
        // 不再整段丢弃 assistant(tool_calls)，两种形状都不会让上游 400。
        assertEquals(
            listOf("system", "user", "assistant", "tool", "user"),
            working.map { it.role }
        )
        assertEquals(
            AgentToolHistoryRepair.MISSING_TOOL_RESULT,
            working[3].content
        )
    }
}
