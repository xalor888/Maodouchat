package com.maodouchat.domain.messaging

import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 落库历史里 `MaodouAgentService` 写 tool 回执时不带 toolCallId，且 assistant
 * 的 tool_calls 不会落库。第二轮请求若原样发给上游，会得到
 * 「tool message without a preceding tool_calls」400。三种协议的请求体
 * 都必须把这类孤儿回执剔除。
 */
class OrphanToolHistoryCodecTest {

    private val provider = LocalAiProvider(
        id = "p",
        name = "local",
        baseUrl = "https://example.invalid/v1",
        apiKey = "k",
        model = "m",
    )

    private val persistedHistory = listOf(
        AgentChatMessage(role = "user", content = "列出会话"),
        AgentChatMessage(role = "tool", content = "3 个会话", toolName = "list_chats"),
        AgentChatMessage(role = "assistant", content = "你有 3 个会话"),
        AgentChatMessage(role = "user", content = "谢谢")
    )

    @Test
    fun `chat completions omits orphan tool messages`() {
        val messages = LocalAiProtocolCodec.chatCompletionsBody(provider, persistedHistory, null, false)
            .getJSONArray("messages")

        val roles = (0 until messages.length()).map { messages.getJSONObject(it).getString("role") }
        assertEquals(listOf("user", "assistant", "user"), roles)
        assertTrue(roles.none { it == "tool" })
    }

    @Test
    fun `responses omits orphan function_call_output`() {
        val input = LocalAiProtocolCodec.responsesBody(provider, persistedHistory, null, false)
            .getJSONArray("input")

        val types = (0 until input.length()).map { input.getJSONObject(it).optString("type") }
        assertTrue(types.none { it == "function_call_output" })
        assertEquals(listOf("user", "assistant", "user"), (0 until input.length()).map {
            input.getJSONObject(it).getString("role")
        })
    }

    @Test
    fun `anthropic omits orphan tool_result blocks`() {
        val messages = LocalAiProtocolCodec.anthropicBody(provider, persistedHistory, null, false)
            .getJSONArray("messages")

        val blocks = (0 until messages.length()).flatMap { i ->
            val content = messages.getJSONObject(i).opt("content")
            if (content is org.json.JSONArray) {
                (0 until content.length()).map { content.getJSONObject(it).optString("type") }
            } else {
                emptyList()
            }
        }
        assertTrue(blocks.none { it == "tool_result" })
    }

    @Test
    fun `valid assistant tool pair is preserved by the codec`() {
        val pair = listOf(
            AgentChatMessage(role = "user", content = "列出会话"),
            AgentChatMessage(
                role = "assistant",
                content = "",
                toolCalls = listOf(AgentToolCall("call_1", "list_chats", "{}"))
            ),
            AgentChatMessage(role = "tool", content = "3 个会话", toolCallId = "call_1")
        )

        val messages = LocalAiProtocolCodec.chatCompletionsBody(provider, pair, null, false)
            .getJSONArray("messages")

        val tool = messages.getJSONObject(2)
        assertEquals("tool", tool.getString("role"))
        assertEquals("call_1", tool.getString("tool_call_id"))
        assertEquals("call_1", JSONObject(messages.getJSONObject(1).toString())
            .getJSONArray("tool_calls").getJSONObject(0).getString("id"))
    }
}
