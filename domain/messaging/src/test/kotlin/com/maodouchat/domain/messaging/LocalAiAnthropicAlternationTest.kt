package com.maodouchat.domain.messaging

import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Anthropic Messages 要求 user/assistant 严格交替，连续同角色会直接 400。
 *
 * 现场：一轮失败后历史里留下一条 user 行，用户再发一条 → 历史里两条连续 user。
 * OpenAI Chat Completions 与 Responses 都接受连续 user，所以这个问题只在
 * Anthropic 协议上暴露，之前没有任何测试盯着。
 */
class LocalAiAnthropicAlternationTest {

    private val provider = LocalAiProvider(
        id = "p", name = "n", baseUrl = "https://example.invalid",
        apiKey = "k", model = "m", protocol = LocalAiProtocol.ANTHROPIC_MESSAGES
    )

    private fun roles(messages: List<AgentChatMessage>): List<String> =
        LocalAiAnthropicEncode.anthropicBody(provider, messages, null, stream = false)
            .getJSONArray("messages")
            .let { array -> (0 until array.length()).map { array.getJSONObject(it).getString("role") } }

    @Test
    fun `consecutive user rows are merged into one turn`() {
        val messages = listOf(
            AgentChatMessage("system", "sys"),
            AgentChatMessage("user", "第一句（上一轮失败了）"),
            AgentChatMessage("user", "第二句")
        )
        assertEquals(listOf("user"), roles(messages))

        val content = LocalAiAnthropicEncode.anthropicBody(provider, messages, null, stream = false)
            .getJSONArray("messages").getJSONObject(0).opt("content")
        val texts = when (content) {
            is org.json.JSONArray -> (0 until content.length()).joinToString("|") {
                content.getJSONObject(it).optString("text")
            }
            else -> content.toString()
        }
        assertTrue(texts.contains("第一句"), "合并后不能丢上一条用户消息：$texts")
        assertTrue(texts.contains("第二句"), "合并后不能丢最新用户消息：$texts")
    }

    @Test
    fun `roles always alternate for a realistic failed then retried history`() {
        val messages = listOf(
            AgentChatMessage("system", "sys"),
            AgentChatMessage("user", "看下会话"),
            AgentChatMessage("assistant", "好的"),
            AgentChatMessage("user", "第一句（失败）"),
            AgentChatMessage("user", "第二句"),
            AgentChatMessage("assistant", "答"),
            AgentChatMessage("assistant", ""),
            AgentChatMessage("user", "第三句")
        )
        val encoded = roles(messages)
        assertTrue(encoded.size >= 2)
        encoded.zipWithNext().forEach { (a, b) ->
            assertTrue(a != b, "角色必须交替，实际=$encoded")
        }
    }

    @Test
    fun `tool results still attach to the preceding assistant turn`() {
        val messages = listOf(
            AgentChatMessage("system", "sys"),
            AgentChatMessage("user", "列会话"),
            AgentChatMessage(
                "assistant", "",
                toolCalls = listOf(AgentToolCall("c1", "list_chats", "{}"))
            ),
            AgentChatMessage("tool", "Alice\tchat-1", toolCallId = "c1", toolName = "list_chats"),
            AgentChatMessage("assistant", "一共 1 个会话")
        )
        val body = LocalAiAnthropicEncode.anthropicBody(provider, messages, null, stream = false)
        val array = body.getJSONArray("messages")
        val encoded = (0 until array.length()).map { array.getJSONObject(it).getString("role") }
        // tool_result 按 Anthropic 规范必须落在 assistant(tool_use) 之后的一条 user 轮里。
        assertEquals(listOf("user", "assistant", "user", "assistant"), encoded)
        encoded.zipWithNext().forEach { (a, b) -> assertTrue(a != b, "角色必须交替，实际=$encoded") }
        val assistantContent = array.getJSONObject(1).getJSONArray("content")
        val types = (0 until assistantContent.length()).map { assistantContent.getJSONObject(it).getString("type") }
        assertEquals(listOf("tool_use"), types)
        val toolResult = array.getJSONObject(2).getJSONArray("content")
        assertEquals("tool_result", toolResult.getJSONObject(0).getString("type"))
        assertEquals("c1", toolResult.getJSONObject(0).getString("tool_use_id"))
    }

    @Test
    fun `empty assistant rows do not create back to back assistant turns`() {
        val messages = listOf(
            AgentChatMessage("system", "sys"),
            AgentChatMessage("user", "q"),
            AgentChatMessage("assistant", ""),
            AgentChatMessage("assistant", "a")
        )
        val encoded = roles(messages)
        encoded.zipWithNext().forEach { (a, b) ->
            assertTrue(a != b, "角色必须交替，实际=$encoded")
        }
        val body = LocalAiAnthropicEncode.anthropicBody(provider, messages, null, stream = false)
        assertTrue(JSONObject(body.toString()).has("system"))
    }
}
