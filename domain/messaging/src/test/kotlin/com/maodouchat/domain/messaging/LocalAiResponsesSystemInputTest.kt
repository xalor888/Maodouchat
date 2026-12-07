package com.maodouchat.domain.messaging

import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Responses 协议把系统提示塞进 `input` 数组，且把历史里的 system 行也原样塞进去。
 *
 * Responses 的 `input` 条目只接受 user / assistant / function_call /
 * function_call_output 等类型；把 `role=system` 混进 input 会被上游拒绝
 * （系统提示应走 `instructions`）。同时 `AgentTurnMessages` 每轮都会追加一条
 * system 提示，重试时历史里会出现多条 system。
 */
class LocalAiResponsesSystemInputTest {

    private val provider = LocalAiProvider(
        id = "p", name = "n", baseUrl = "https://example.invalid",
        apiKey = "k", model = "m", protocol = LocalAiProtocol.OPENAI_RESPONSES
    )

    private fun inputTypes(messages: List<AgentChatMessage>): List<String> {
        val array = LocalAiResponsesEncode.responsesBody(provider, messages, null, stream = false)
            .getJSONArray("input")
        return (0 until array.length()).map { array.getJSONObject(it).optString("type", "") }
    }

    @Test
    fun `system prompts never appear inside input`() {
        val messages = listOf(
            AgentChatMessage("system", "sys"),
            AgentChatMessage("user", "hi"),
            AgentChatMessage("assistant", "hello")
        )
        val body = LocalAiResponsesEncode.responsesBody(provider, messages, null, stream = false)
        val input = body.getJSONArray("input")
        val roles = (0 until input.length()).map { input.getJSONObject(it).optString("role", "") }
        assertFalse(roles.contains("system"), "input 里不能有 role=system：$roles")
        assertEquals("sys", body.optString("instructions"), "系统提示应走 instructions")
    }

    @Test
    fun `multiple system rows are joined into instructions`() {
        val messages = listOf(
            AgentChatMessage("system", "第一条系统提示"),
            AgentChatMessage("system", "第二条系统提示"),
            AgentChatMessage("user", "hi")
        )
        val body = LocalAiResponsesEncode.responsesBody(provider, messages, null, stream = false)
        val instructions = body.optString("instructions")
        assertTrue(instructions.contains("第一条系统提示"), instructions)
        assertTrue(instructions.contains("第二条系统提示"), instructions)
        assertEquals(1, body.getJSONArray("input").length())
    }

    @Test
    fun `tool call and output keep their responses shape`() {
        val messages = listOf(
            AgentChatMessage("system", "sys"),
            AgentChatMessage("user", "列会话"),
            AgentChatMessage(
                "assistant", "",
                toolCalls = listOf(AgentToolCall("c1", "list_chats", "{}"))
            ),
            AgentChatMessage("tool", "Alice", toolCallId = "c1", toolName = "list_chats"),
            AgentChatMessage("assistant", "完成")
        )
        val array = LocalAiResponsesEncode.responsesBody(provider, messages, null, stream = false)
            .getJSONArray("input")
        val types = (0 until array.length()).map { array.getJSONObject(it).optString("type") }
        assertEquals(listOf("", "function_call", "function_call_output", ""), types)
        assertEquals("c1", array.getJSONObject(1).getString("call_id"))
        assertEquals("c1", array.getJSONObject(2).getString("call_id"))
    }

    @Test
    fun `no system rows means no instructions key`() {
        val body = LocalAiResponsesEncode.responsesBody(
            provider,
            listOf(AgentChatMessage("user", "hi")),
            null,
            stream = false
        )
        assertFalse(body.has("instructions"))
        assertTrue(JSONObject(body.toString()).getJSONArray("input").length() == 1)
    }
}
