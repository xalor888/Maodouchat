package com.maodouchat.domain.messaging

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

// AI 协议分发 parseByProtocol 的 fuzz：同一载荷在三协议下各有各的归宿，
// 随机文本/工具调用都对照手写 oracle；零生产改动。
class AiProtocolDispatchFuzzTest {

    private fun esc(s: String): String = buildString {
        for (c in s) {
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(c)
            }
        }
    }

    private fun chatPayload(content: String?, reasoning: String?, calls: List<AgentToolCall>): String {
        val message = buildString {
            append("{")
            if (content != null) append("\"content\":\"${esc(content)}\",")
            if (reasoning != null) append("\"reasoning_content\":\"${esc(reasoning)}\",")
            if (calls.isNotEmpty()) {
                append("\"tool_calls\":[")
                append(calls.joinToString(",") {
                    "{\"id\":\"${esc(it.id)}\",\"type\":\"function\"," +
                        "\"function\":{\"name\":\"${esc(it.name)}\",\"arguments\":\"${esc(it.argumentsJson)}\"}}"
                })
                append("],")
            }
            append("\"role\":\"assistant\"}")
        }
        return "{\"choices\":[{\"message\":$message}]}"
    }

    private fun chatExpected(content: String?, reasoning: String?, calls: List<AgentToolCall>): LocalAiCompletion {
        val text = when {
            content != null && content.isNotEmpty() -> content
            reasoning != null -> reasoning
            else -> content ?: ""
        }
        return if (calls.isNotEmpty()) LocalAiCompletion.Tools(calls, text) else LocalAiCompletion.Text(text)
    }

    private sealed interface RespItem {
        data class Message(val text: String) : RespItem
        data class Func(val id: String, val name: String, val args: String) : RespItem
    }

    private fun responsesPayload(items: List<RespItem>, rootText: String?): String {
        val output = items.joinToString(",", "[", "]") {
            when (it) {
                is RespItem.Message ->
                    "{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"${esc(it.text)}\"}]}"
                is RespItem.Func ->
                    "{\"type\":\"function_call\",\"call_id\":\"${esc(it.id)}\",\"name\":\"${esc(it.name)}\",\"arguments\":\"${esc(it.args)}\"}"
            }
        }
        val root = if (rootText != null) ",\"output_text\":\"${esc(rootText)}\"" else ""
        return "{\"output\":$output$root}"
    }

    private fun responsesExpected(items: List<RespItem>, rootText: String?): LocalAiCompletion {
        val text = buildString { items.filterIsInstance<RespItem.Message>().forEach { append(it.text) } }
        val calls = items.filterIsInstance<RespItem.Func>().map {
            AgentToolCall(it.id, it.name, it.args.ifBlank { "{}" })
        }
        // 文本空白时把根 output_text 追加在后面，不是替换。
        val finalText = if (text.isBlank()) text + (rootText ?: "") else text
        return if (calls.isNotEmpty()) LocalAiCompletion.Tools(calls, finalText) else LocalAiCompletion.Text(finalText)
    }

    private sealed interface AnthBlock {
        data class Text(val text: String) : AnthBlock
        data class Tool(val id: String, val name: String, val input: Int?) : AnthBlock
    }

    private fun anthropicPayload(blocks: List<AnthBlock>): String {
        val content = blocks.joinToString(",", "[", "]") {
            when (it) {
                is AnthBlock.Text -> "{\"type\":\"text\",\"text\":\"${esc(it.text)}\"}"
                is AnthBlock.Tool -> {
                    val input = if (it.input != null) "\"input\":{\"k\":${it.input}}" else "\"input\":null"
                    "{\"type\":\"tool_use\",\"id\":\"${esc(it.id)}\",\"name\":\"${esc(it.name)}\",$input}"
                }
            }
        }
        return "{\"content\":$content}"
    }

    private fun anthropicExpected(blocks: List<AnthBlock>): LocalAiCompletion {
        val text = buildString { blocks.filterIsInstance<AnthBlock.Text>().forEach { append(it.text) } }
        val calls = blocks.filterIsInstance<AnthBlock.Tool>().map {
            // input 写成 JSON null 时 org.json 给的是 JSONObject.NULL，toString 得 "null"；
            // 只有 key 缺失时才落 "{}"。
            AgentToolCall(it.id, it.name, if (it.input != null) "{\"k\":${it.input}}" else "null")
        }
        return if (calls.isNotEmpty()) LocalAiCompletion.Tools(calls, text) else LocalAiCompletion.Text(text)
    }

    private fun word(random: Random): String {
        val alphabet = ('a'..'z') + ('0'..'9') + listOf(' ', '-', '_', '.')
        return buildString { repeat(random.nextInt(0, 9)) { append(alphabet.random(random)) } }
    }

    @Test
    fun `random chat payloads dispatch to chat completions only`() {
        val random = Random(239201)
        repeat(200) {
            val content = if (random.nextBoolean()) word(random) else null
            val reasoning = if (random.nextBoolean()) word(random) else null
            val calls = List(random.nextInt(0, 3)) {
                AgentToolCall("call_${random.nextInt(1000)}", "tool$it", "{\"q\":\"${word(random)}\"}")
            }
            val payload = chatPayload(content, reasoning, calls)
            assertEquals(chatExpected(content, reasoning, calls), OpenAiCompatChatClient.parseByProtocol(LocalAiProtocol.OPENAI_CHAT_COMPLETIONS, payload))
            // 同一载荷在另两协议下没有 choices/content 键可读，一律落空文本。
            assertEquals(LocalAiCompletion.Text(""), OpenAiCompatChatClient.parseByProtocol(LocalAiProtocol.OPENAI_RESPONSES, payload))
            assertEquals(LocalAiCompletion.Text(""), OpenAiCompatChatClient.parseByProtocol(LocalAiProtocol.ANTHROPIC_MESSAGES, payload))
        }
    }

    @Test
    fun `random responses payloads dispatch to responses only`() {
        val random = Random(239202)
        repeat(200) {
            val items = List(random.nextInt(0, 4)) {
                if (random.nextBoolean()) RespItem.Message(word(random))
                else RespItem.Func("call_${random.nextInt(1000)}", "fn$it", if (random.nextBoolean()) "{\"n\":${random.nextInt(10)}}" else "")
            }
            val rootText = if (random.nextBoolean()) word(random) else null
            val payload = responsesPayload(items, rootText)
            assertEquals(responsesExpected(items, rootText), OpenAiCompatChatClient.parseByProtocol(LocalAiProtocol.OPENAI_RESPONSES, payload))
            assertEquals(LocalAiCompletion.Error("模型没有 choices"), OpenAiCompatChatClient.parseByProtocol(LocalAiProtocol.OPENAI_CHAT_COMPLETIONS, payload))
            assertEquals(LocalAiCompletion.Text(""), OpenAiCompatChatClient.parseByProtocol(LocalAiProtocol.ANTHROPIC_MESSAGES, payload))
        }
    }

    @Test
    fun `random anthropic payloads dispatch to anthropic only`() {
        val random = Random(239203)
        repeat(200) {
            val blocks = List(random.nextInt(0, 4)) {
                if (random.nextBoolean()) AnthBlock.Text(word(random))
                else AnthBlock.Tool("toolu_${random.nextInt(1000)}", "tool$it", if (random.nextBoolean()) random.nextInt(100) else null)
            }
            val payload = anthropicPayload(blocks)
            assertEquals(anthropicExpected(blocks), OpenAiCompatChatClient.parseByProtocol(LocalAiProtocol.ANTHROPIC_MESSAGES, payload))
            assertEquals(LocalAiCompletion.Error("模型没有 choices"), OpenAiCompatChatClient.parseByProtocol(LocalAiProtocol.OPENAI_CHAT_COMPLETIONS, payload))
            assertEquals(LocalAiCompletion.Text(""), OpenAiCompatChatClient.parseByProtocol(LocalAiProtocol.OPENAI_RESPONSES, payload))
        }
    }

    @Test
    fun `pinned payloads and invalid inputs`() {
        // 带转义的文本走 JSON 解码，不走原文。
        val escaped = chatPayload("a\"b\nc", null, emptyList())
        assertEquals(
            LocalAiCompletion.Text("a\"b\nc"),
            OpenAiCompatChatClient.parseByProtocol(LocalAiProtocol.OPENAI_CHAT_COMPLETIONS, escaped),
        )
        // 空 content 回落到 reasoning_content。
        val reasoning = chatPayload("", "thinking", emptyList())
        assertEquals(
            LocalAiCompletion.Text("thinking"),
            OpenAiCompatChatClient.parseByProtocol(LocalAiProtocol.OPENAI_CHAT_COMPLETIONS, reasoning),
        )
        // 工具调用带空 arguments 时补 "{}"。
        val tools = responsesPayload(listOf(RespItem.Func("call_9", "calc", "")), null)
        assertEquals(
            LocalAiCompletion.Tools(listOf(AgentToolCall("call_9", "calc", "{}")), ""),
            OpenAiCompatChatClient.parseByProtocol(LocalAiProtocol.OPENAI_RESPONSES, tools),
        )
        // 空对象在三协议下各有各的归宿。
        for (protocol in LocalAiProtocol.entries) {
            val expected = when (protocol) {
                LocalAiProtocol.OPENAI_CHAT_COMPLETIONS -> LocalAiCompletion.Error("模型没有 choices")
                else -> LocalAiCompletion.Text("")
            }
            assertEquals(expected, OpenAiCompatChatClient.parseByProtocol(protocol, "{}"))
        }
        // 非 JSON 一律是 Error，三个协议不例外。
        for (protocol in LocalAiProtocol.entries) {
            assertEquals(LocalAiCompletion.Error("模型返回不是 JSON"), OpenAiCompatChatClient.parseByProtocol(protocol, "not json"))
            assertEquals(LocalAiCompletion.Error("模型返回不是 JSON"), OpenAiCompatChatClient.parseByProtocol(protocol, ""))
            assertEquals(LocalAiCompletion.Error("模型返回不是 JSON"), OpenAiCompatChatClient.parseByProtocol(protocol, "{\"choices\":"))
        }
        // 空 choices 与非数组 output 都落空，不抛错。
        assertEquals(
            LocalAiCompletion.Error("模型没有 choices"),
            OpenAiCompatChatClient.parseByProtocol(LocalAiProtocol.OPENAI_CHAT_COMPLETIONS, "{\"choices\":[]}"),
        )
        assertEquals(
            LocalAiCompletion.Text(""),
            OpenAiCompatChatClient.parseByProtocol(LocalAiProtocol.OPENAI_RESPONSES, "{\"output\":\"nope\"}"),
        )
    }
}
