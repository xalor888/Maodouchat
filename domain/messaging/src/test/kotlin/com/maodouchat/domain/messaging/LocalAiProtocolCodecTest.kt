package com.maodouchat.domain.messaging

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.Test

class LocalAiProtocolCodecTest {

    private val provider = LocalAiProvider(
        id = "p",
        name = "t",
        baseUrl = "https://api.openai.com/v1",
        apiKey = "k",
        model = "m",
        protocol = LocalAiProtocol.OPENAI_CHAT_COMPLETIONS,
        temperature = 0.2,
        maxTokens = 256,
        historyMessageLimit = 12
    )

    // AgentToolPolicy 已迁入 :domain:messaging，core/model 测试只取一条同形工具描述。
    private fun sampleToolJson(): List<Map<String, Any?>> = listOf(
        mapOf(
            "type" to "function",
            "function" to mapOf(
                "name" to "list_chats",
                "description" to "列出会话",
                "parameters" to mapOf(
                    "type" to "object",
                    "properties" to emptyMap<String, Any?>(),
                    "required" to emptyList<String>()
                )
            )
        )
    )

    @Test
    fun `parse protocol aliases`() {
        assertEquals(LocalAiProtocol.OPENAI_RESPONSES, LocalAiProtocolCodec.parseProtocol("responses"))
        assertEquals(LocalAiProtocol.ANTHROPIC_MESSAGES, LocalAiProtocolCodec.parseProtocol("anthropic"))
        assertEquals(LocalAiProtocol.OPENAI_CHAT_COMPLETIONS, LocalAiProtocolCodec.parseProtocol("chat"))
    }

    @Test
    fun `chat completions body includes sampling and tools`() {
        val body = LocalAiProtocolCodec.chatCompletionsBody(
            provider,
            listOf(AgentChatMessage(role = "user", content = "hi")),
            sampleToolJson(),
            stream = true
        )
        assertEquals("m", body.getString("model"))
        assertEquals(true, body.getBoolean("stream"))
        assertEquals(256, body.getInt("max_tokens"))
        assertEquals(0.2, body.getDouble("temperature"), 0.0)
        assertTrue(body.has("tools"))
    }

    @Test
    fun `responses body uses input array`() {
        val body = LocalAiProtocolCodec.responsesBody(
            provider.copy(protocol = LocalAiProtocol.OPENAI_RESPONSES),
            listOf(AgentChatMessage(role = "user", content = "hi")),
            null,
            stream = false
        )
        assertTrue(body.has("input"))
        assertEquals(256, body.getInt("max_output_tokens"))
    }

    @Test
    fun `anthropic body lifts system message`() {
        val body = LocalAiProtocolCodec.anthropicBody(
            provider.copy(protocol = LocalAiProtocol.ANTHROPIC_MESSAGES),
            listOf(
                AgentChatMessage(role = "system", content = "sys"),
                AgentChatMessage(role = "user", content = "hi")
            ),
            null,
            stream = false
        )
        assertEquals("sys", body.getString("system"))
        assertEquals(1, body.getJSONArray("messages").length())
    }

    @Test
    fun `parse anthropic tool use`() {
        val payload = """
            {"content":[
              {"type":"text","text":"ok"},
              {"type":"tool_use","id":"tu1","name":"list_chats","input":{"query":"a"}}
            ]}
        """.trimIndent()
        val result = LocalAiProtocolCodec.parseAnthropic(payload)
        assertTrue(result is LocalAiCompletion.Tools)
        val tools = result as LocalAiCompletion.Tools
        assertEquals("list_chats", tools.calls.single().name)
        assertTrue(tools.calls.single().argumentsJson.contains("query"))
    }

    @Test
    fun `parse responses function call`() {
        val payload = """
            {"output":[
              {"type":"function_call","call_id":"c1","name":"get_me","arguments":"{}"},
              {"type":"message","content":[{"type":"output_text","text":"hi"}]}
            ]}
        """.trimIndent()
        val result = LocalAiProtocolCodec.parseResponses(payload)
        assertTrue(result is LocalAiCompletion.Tools)
        assertEquals("get_me", (result as LocalAiCompletion.Tools).calls.single().name)
    }

    @Test
    fun `sse visible text prefers content then reasoning`() {
        val mixed = org.json.JSONObject("""{"content":"PONG","reasoning_content":"think"}""")
        assertEquals("PONG", LocalAiProtocolCodec.sseVisibleText(mixed))
        val reasoningOnly = org.json.JSONObject("""{"role":"assistant","reasoning_content":"The user"}""")
        assertEquals("The user", LocalAiProtocolCodec.sseVisibleText(reasoningOnly))
        assertEquals("", LocalAiProtocolCodec.sseVisibleText(org.json.JSONObject("""{"role":"assistant"}""")))
    }

    @Test
    fun `parse sse chat ignores reasoning when content arrives`() {
        val payload = """
            data: {"choices":[{"delta":{"role":"assistant","reasoning_content":"The user"}}]}
            data: {"choices":[{"delta":{"content":"PONG"}}]}
            data: [DONE]
        """.trimIndent()
        val deltas = mutableListOf<String>()
        val result = LocalAiProtocolCodec.parseSseChat(payload) { deltas += it }
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("PONG", (result as LocalAiCompletion.Text).content)
        assertEquals(listOf("PONG"), deltas)
    }

    @Test
    fun `parse sse chat falls back to reasoning when content never arrives`() {
        val payload = """
            data: {"choices":[{"delta":{"reasoning_content":"PONG"}}]}
            data: [DONE]
        """.trimIndent()
        val deltas = mutableListOf<String>()
        val result = LocalAiProtocolCodec.parseSseChat(payload) { deltas += it }
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("PONG", (result as LocalAiCompletion.Text).content)
        assertEquals(listOf("PONG"), deltas)
    }

    @Test
    fun `provider round trip keeps protocol and context`() {
        val original = provider.copy(
            protocol = LocalAiProtocol.ANTHROPIC_MESSAGES,
            extraHeadersJson = """{"X-Test":"1"}""",
            contextWindowTokens = 200_000,
            historyMessageLimit = 40
        )
        val decoded = LocalAiProviderJsonCodec.parseProviders(LocalAiProviderJsonCodec.encodeProviders(listOf(original))).single()
        assertEquals(LocalAiProtocol.ANTHROPIC_MESSAGES, decoded.protocol)
        assertEquals(200_000, decoded.contextWindowTokens)
        assertEquals(40, decoded.historyMessageLimit)
        assertTrue(decoded.extraHeadersJson.contains("X-Test"))
    }


    @Test
    fun `parse protocol covers remaining aliases and fallbacks`() {
        assertEquals(LocalAiProtocol.OPENAI_RESPONSES, LocalAiProtocolCodec.parseProtocol("RESPONSE"))
        assertEquals(LocalAiProtocol.ANTHROPIC_MESSAGES, LocalAiProtocolCodec.parseProtocol("CLAUDE"))
        assertEquals(LocalAiProtocol.OPENAI_RESPONSES, LocalAiProtocolCodec.parseProtocol("OPENAI_RESPONSES"))
        assertEquals(LocalAiProtocol.ANTHROPIC_MESSAGES, LocalAiProtocolCodec.parseProtocol("ANTHROPIC_MESSAGES"))
        assertEquals(LocalAiProtocol.OPENAI_CHAT_COMPLETIONS, LocalAiProtocolCodec.parseProtocol(null))
        assertEquals(LocalAiProtocol.OPENAI_CHAT_COMPLETIONS, LocalAiProtocolCodec.parseProtocol("   "))
        assertEquals(LocalAiProtocol.OPENAI_CHAT_COMPLETIONS, LocalAiProtocolCodec.parseProtocol("gemini"))
        assertEquals(LocalAiProtocol.OPENAI_CHAT_COMPLETIONS, LocalAiProtocolCodec.parseProtocol(" chat "))
    }

    @Test
    fun `extra headers trims drops blank and tolerates malformed`() {
        val headers = LocalAiProtocolCodec.extraHeaders(
            provider.copy(extraHeadersJson = """{"X-A":"  v  ","X-B":"   ","":"z"}""")
        )
        assertEquals(mapOf("X-A" to "v"), headers)
        assertTrue(LocalAiProtocolCodec.extraHeaders(provider.copy(extraHeadersJson = "")).isEmpty())
        assertTrue(LocalAiProtocolCodec.extraHeaders(provider.copy(extraHeadersJson = "{oops")).isEmpty())
    }

    @Test
    fun `toJson converts nested structures and passes scalars through`() {
        assertEquals(org.json.JSONObject.NULL, LocalAiProtocolCodec.toJson(null))
        val mapped = LocalAiProtocolCodec.toJson(mapOf("a" to 1, "b" to listOf("x", null))) as org.json.JSONObject
        assertEquals(1, mapped.getInt("a"))
        assertEquals("x", mapped.getJSONArray("b").getString(0))
        assertTrue(mapped.getJSONArray("b").isNull(1))
        val listed = LocalAiProtocolCodec.toJson(listOf(1, "s")) as org.json.JSONArray
        assertEquals(2, listed.length())
        assertEquals(1, listed.getInt(0))
        assertEquals("s", listed.getString(1))
        assertEquals(5, LocalAiProtocolCodec.toJson(5))
        val obj = org.json.JSONObject("""{"k":"v"}""")
        assertTrue(LocalAiProtocolCodec.toJson(obj) === obj)
    }

    @Test
    fun `parse chat completions text tools and errors`() {
        val text = LocalAiProtocolCodec.parseChatCompletions(
            """{"choices":[{"message":{"role":"assistant","content":"hello"}}]}"""
        )
        assertTrue(text is LocalAiCompletion.Text)
        assertEquals("hello", (text as LocalAiCompletion.Text).content)
        val tools = LocalAiProtocolCodec.parseChatCompletions(
            """{"choices":[{"message":{"role":"assistant","content":"","tool_calls":[{"id":"c1","function":{"name":"list_chats","arguments":"{\"query\":\"a\"}"}}]}}]}"""
        )
        assertTrue(tools is LocalAiCompletion.Tools)
        val call = (tools as LocalAiCompletion.Tools).calls.single()
        assertEquals("list_chats", call.name)
        assertEquals("c1", call.id)
        assertTrue(call.argumentsJson.contains("query"))
        val malformed = LocalAiProtocolCodec.parseChatCompletions("{oops")
        assertTrue(malformed is LocalAiCompletion.Error)
        assertEquals("模型返回不是 JSON", (malformed as LocalAiCompletion.Error).message)
        val noChoices = LocalAiProtocolCodec.parseChatCompletions("{}")
        assertTrue(noChoices is LocalAiCompletion.Error)
        assertEquals("模型没有 choices", (noChoices as LocalAiCompletion.Error).message)
        val emptyChoices = LocalAiProtocolCodec.parseChatCompletions("""{"choices":[]}""")
        assertTrue(emptyChoices is LocalAiCompletion.Error)
        assertEquals("模型没有 choices", (emptyChoices as LocalAiCompletion.Error).message)
    }

    @Test
    fun `sse visible text handles null and non string fields`() {
        assertEquals("", LocalAiProtocolCodec.sseVisibleText(null))
        val mixed = org.json.JSONObject("""{"content":5,"reasoning_content":"r"}""")
        assertEquals("r", LocalAiProtocolCodec.sseVisibleText(mixed))
        val blank = org.json.JSONObject("""{"content":"","reasoning_content":123}""")
        assertEquals("", LocalAiProtocolCodec.sseVisibleText(blank))
    }

    @Test
    fun `sampling and max tokens clamp at the bounds`() {
        val hot = provider.copy(temperature = 5.0, topP = 2.0, maxTokens = 5)
        val chat = LocalAiProtocolCodec.chatCompletionsBody(hot, emptyList(), null, stream = false)
        assertEquals(2.0, chat.getDouble("temperature"), 0.0)
        assertEquals(1.0, chat.getDouble("top_p"), 0.0)
        assertEquals(16, chat.getInt("max_tokens"))
        val huge = provider.copy(maxTokens = 999_999)
        assertEquals(
            128_000,
            LocalAiProtocolCodec.chatCompletionsBody(huge, emptyList(), null, stream = false).getInt("max_tokens")
        )
        val anthropic = LocalAiProtocolCodec.anthropicBody(
            provider.copy(protocol = LocalAiProtocol.ANTHROPIC_MESSAGES, temperature = 5.0),
            emptyList(), null, stream = false
        )
        assertEquals(1.0, anthropic.getDouble("temperature"), 0.0)
        val cold = provider.copy(temperature = -1.0)
        assertEquals(
            0.0,
            LocalAiProtocolCodec.chatCompletionsBody(cold, emptyList(), null, stream = false).getDouble("temperature"),
            0.0
        )
    }

    @Test
    fun `chat completions body encodes tool calls and results`() {
        val messages = listOf(
            AgentChatMessage(role = "user", content = "hi"),
            AgentChatMessage(
                role = "assistant",
                content = "",
                toolCalls = listOf(AgentToolCall("c1", "list_chats", "{}"))
            ),
            AgentChatMessage(role = "tool", content = "res", toolCallId = "c1", toolName = "list_chats")
        )
        val body = LocalAiProtocolCodec.chatCompletionsBody(provider, messages, null, stream = false)
        val encoded = body.getJSONArray("messages")
        assertEquals(3, encoded.length())
        assertEquals("hi", encoded.getJSONObject(0).getString("content"))
        val calls = encoded.getJSONObject(1).getJSONArray("tool_calls")
        assertEquals("c1", calls.getJSONObject(0).getString("id"))
        assertEquals("function", calls.getJSONObject(0).getString("type"))
        assertEquals("list_chats", calls.getJSONObject(0).getJSONObject("function").getString("name"))
        assertEquals("{}", calls.getJSONObject(0).getJSONObject("function").getString("arguments"))
        assertEquals("res", encoded.getJSONObject(2).getString("content"))
        assertEquals("c1", encoded.getJSONObject(2).getString("tool_call_id"))
        assertEquals("list_chats", encoded.getJSONObject(2).getString("name"))
        val unnamed = LocalAiProtocolCodec.chatCompletionsBody(
            provider,
            listOf(
                AgentChatMessage(
                    role = "assistant",
                    content = "",
                    toolCalls = listOf(AgentToolCall("c9", "list_chats", "{}"))
                ),
                AgentChatMessage(role = "tool", content = "res", toolCallId = "c9")
            ),
            null, stream = false
        )
        assertFalse(unnamed.getJSONArray("messages").getJSONObject(1).has("name"))
    }

    @Test
    fun `responses body flattens tools and encodes tool traffic`() {
        val tools = sampleToolJson()
        val expectedName = (tools.single()["function"] as Map<*, *>)["name"] as String
        val body = LocalAiProtocolCodec.responsesBody(provider, emptyList(), tools, stream = true)
        assertEquals(false, body.getBoolean("stream"))
        assertEquals("auto", body.getString("tool_choice"))
        val encodedTools = body.getJSONArray("tools")
        assertEquals(1, encodedTools.length())
        assertEquals("function", encodedTools.getJSONObject(0).getString("type"))
        assertEquals(expectedName, encodedTools.getJSONObject(0).getString("name"))
        val traffic = LocalAiProtocolCodec.responsesBody(
            provider, listOf(
                AgentChatMessage(
                    role = "assistant",
                    content = "",
                    toolCalls = listOf(AgentToolCall("c1", "list_chats", "{}"))
                ),
                AgentChatMessage(role = "tool", content = "res", toolCallId = "c1")
            ), null, stream = false
        )
        val input = traffic.getJSONArray("input")
        assertEquals(2, input.length())
        assertEquals("function_call", input.getJSONObject(0).getString("type"))
        assertEquals("c1", input.getJSONObject(0).getString("call_id"))
        assertEquals("function_call_output", input.getJSONObject(1).getString("type"))
        assertEquals("c1", input.getJSONObject(1).getString("call_id"))
        assertEquals("res", input.getJSONObject(1).getString("output"))
    }

    @Test
    fun `anthropic body joins system prompts and flushes tool results`() {
        val joined = LocalAiProtocolCodec.anthropicBody(
            provider.copy(protocol = LocalAiProtocol.ANTHROPIC_MESSAGES),
            listOf(
                AgentChatMessage(role = "system", content = "a"),
                AgentChatMessage(role = "system", content = "b"),
                AgentChatMessage(role = "user", content = "hi")
            ),
            null, stream = false
        )
        assertEquals("a\nb", joined.getString("system"))
        assertEquals(1, joined.getJSONArray("messages").length())
        assertEquals("hi", joined.getJSONArray("messages").getJSONObject(0).getString("content"))
        val blankSystem = LocalAiProtocolCodec.anthropicBody(
            provider.copy(protocol = LocalAiProtocol.ANTHROPIC_MESSAGES),
            listOf(
                AgentChatMessage(role = "system", content = "  "),
                AgentChatMessage(role = "user", content = "hi")
            ),
            null, stream = false
        )
        assertFalse(blankSystem.has("system"))
        val flushed = LocalAiProtocolCodec.anthropicBody(
            provider.copy(protocol = LocalAiProtocol.ANTHROPIC_MESSAGES),
            listOf(
                AgentChatMessage(
                    role = "assistant",
                    content = "",
                    toolCalls = listOf(AgentToolCall("c1", "list_chats", "{}"))
                ),
                AgentChatMessage(role = "tool", content = "res", toolCallId = "c1"),
                AgentChatMessage(role = "user", content = "hi")
            ),
            null, stream = false
        )
        val messages = flushed.getJSONArray("messages")
        // 2026-12-07：Anthropic 要求 user/assistant 严格交替，tool_result 轮之后
        // 紧跟的 user 文本会并入同一轮（块数组：tool_result + text），不再另起一轮。
        assertEquals(2, messages.length())
        assertEquals("assistant", messages.getJSONObject(0).getString("role"))
        val toolUse = messages.getJSONObject(0).getJSONArray("content").getJSONObject(0)
        assertEquals("tool_use", toolUse.getString("type"))
        assertEquals("c1", toolUse.getString("id"))
        assertEquals("user", messages.getJSONObject(1).getString("role"))
        val merged = messages.getJSONObject(1).getJSONArray("content")
        val toolResult = merged.getJSONObject(0)
        assertEquals("tool_result", toolResult.getString("type"))
        assertEquals("c1", toolResult.getString("tool_use_id"))
        assertEquals("res", toolResult.getString("content"))
        assertEquals("hi", merged.getJSONObject(1).getString("text"))
    }

    @Test
    fun `response parsers and sse handle error and fallback edges`() {
        val malformed = LocalAiProtocolCodec.parseResponses("{oops")
        assertTrue(malformed is LocalAiCompletion.Error)
        assertEquals("模型返回不是 JSON", (malformed as LocalAiCompletion.Error).message)
        val textOnly = LocalAiProtocolCodec.parseResponses(
            """{"output":[{"type":"message","content":[{"type":"output_text","text":"he"},{"type":"text","text":"llo"}]}]}"""
        )
        assertTrue(textOnly is LocalAiCompletion.Text)
        assertEquals("hello", (textOnly as LocalAiCompletion.Text).content)
        val noInput = LocalAiProtocolCodec.parseAnthropic(
            """{"content":[{"type":"tool_use","id":"tu1","name":"list_chats"}]}"""
        )
        assertTrue(noInput is LocalAiCompletion.Tools)
        val call = (noInput as LocalAiCompletion.Tools).calls.single()
        assertEquals("tu1", call.id)
        assertEquals("{}", call.argumentsJson)
        val emptyStream = LocalAiProtocolCodec.parseSseChat("data: [DONE]\n") { error("no delta expected") }
        assertTrue(emptyStream is LocalAiCompletion.Error)
        assertEquals("empty stream", (emptyStream as LocalAiCompletion.Error).message)
    }


    @Test
    fun `parse sse chat ignores non-data lines`() {
        val payload = """
            : ping
            event: message
            data: {"choices":[{"delta":{"content":"hi"}}]}
            data: [DONE]
        """.trimIndent()
        val deltas = mutableListOf<String>()
        val result = LocalAiProtocolCodec.parseSseChat(payload) { deltas += it }
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("hi", (result as LocalAiCompletion.Text).content)
        assertEquals(listOf("hi"), deltas)
    }

    @Test
    fun `parse sse chat skips malformed data lines`() {
        val payload = """
            data: {oops
            data: {"choices":[{"delta":{"content":"ok"}}]}
            data: [DONE]
        """.trimIndent()
        val deltas = mutableListOf<String>()
        val result = LocalAiProtocolCodec.parseSseChat(payload) { deltas += it }
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("ok", (result as LocalAiCompletion.Text).content)
        assertEquals(listOf("ok"), deltas)
    }

    @Test
    fun `parse sse chat drops reasoning once content has started`() {
        val payload = """
            data: {"choices":[{"delta":{"content":"A"}}]}
            data: {"choices":[{"delta":{"reasoning_content":"R"}}]}
            data: [DONE]
        """.trimIndent()
        val deltas = mutableListOf<String>()
        val result = LocalAiProtocolCodec.parseSseChat(payload) { deltas += it }
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("A", (result as LocalAiCompletion.Text).content)
        assertEquals(listOf("A"), deltas)
    }

    @Test
    fun `parse sse chat concatenates split content chunks`() {
        val payload = """
            data: {"choices":[{"delta":{"content":"Hel"}}]}
            data: {"choices":[{"delta":{"content":"lo"}}]}
            data: [DONE]
        """.trimIndent()
        val deltas = mutableListOf<String>()
        val result = LocalAiProtocolCodec.parseSseChat(payload) { deltas += it }
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("Hello", (result as LocalAiCompletion.Text).content)
        assertEquals(listOf("Hel", "lo"), deltas)
    }

    @Test
    fun `parse sse chat reads delta object fallback shape`() {
        val payload = """
            data: {"delta":{"text":[{"text":"hi"}]}}
            data: [DONE]
        """.trimIndent()
        val deltas = mutableListOf<String>()
        val result = LocalAiProtocolCodec.parseSseChat(payload) { deltas += it }
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("hi", (result as LocalAiCompletion.Text).content)
        assertEquals(listOf("hi"), deltas)
    }

    @Test
    fun `parse protocol accepts mixed case and padded aliases`() {
        assertEquals(LocalAiProtocol.OPENAI_RESPONSES, LocalAiProtocolCodec.parseProtocol("Responses"))
        assertEquals(LocalAiProtocol.ANTHROPIC_MESSAGES, LocalAiProtocolCodec.parseProtocol("AnThRoPiC"))
        assertEquals(LocalAiProtocol.OPENAI_RESPONSES, LocalAiProtocolCodec.parseProtocol("  responses  "))
        assertEquals(LocalAiProtocol.ANTHROPIC_MESSAGES, LocalAiProtocolCodec.parseProtocol("  CLAUDE "))
    }

    @Test
    fun `chat completions body keeps requested stream only without tools`() {
        val streamed = LocalAiProtocolCodec.chatCompletionsBody(provider, emptyList(), null, stream = true)
        assertTrue(streamed.getBoolean("stream"))
        val unstreamed = LocalAiProtocolCodec.chatCompletionsBody(provider, emptyList(), null, stream = false)
        assertFalse(unstreamed.getBoolean("stream"))
    }

    @Test
    fun `chat completions body omits null sampling keys but keeps max tokens`() {
        val body = LocalAiProtocolCodec.chatCompletionsBody(
            provider.copy(temperature = null, topP = null), emptyList(), null, stream = false
        )
        assertFalse(body.has("temperature"))
        assertFalse(body.has("top_p"))
        assertEquals(256, body.getInt("max_tokens"))
    }

    @Test
    fun `parse responses reads tool call type and root output text fallback`() {
        val tools = LocalAiProtocolCodec.parseResponses(
            """{"output":[{"type":"tool_call","id":"x1","function":{"name":"list_chats","arguments":"{}"}}]}"""
        )
        assertTrue(tools is LocalAiCompletion.Tools)
        val call = (tools as LocalAiCompletion.Tools).calls.single()
        assertEquals("x1", call.id)
        assertEquals("list_chats", call.name)
        assertEquals("{}", call.argumentsJson)
        val fallback = LocalAiProtocolCodec.parseResponses("""{"output":[],"output_text":"hi"}""")
        assertTrue(fallback is LocalAiCompletion.Text)
        assertEquals("hi", (fallback as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parse anthropic concatenates text blocks and keeps scalar tool input`() {
        val text = LocalAiProtocolCodec.parseAnthropic(
            """{"content":[{"type":"text","text":"Hel"},{"type":"text","text":"lo"}]}"""
        )
        assertTrue(text is LocalAiCompletion.Text)
        assertEquals("Hello", (text as LocalAiCompletion.Text).content)
        val tools = LocalAiProtocolCodec.parseAnthropic(
            """{"content":[{"type":"tool_use","id":"t1","name":"list_chats","input":"raw"}]}"""
        )
        assertTrue(tools is LocalAiCompletion.Tools)
        val call = (tools as LocalAiCompletion.Tools).calls.single()
        assertEquals("t1", call.id)
        assertEquals("raw", call.argumentsJson)
    }

    @Test
    fun `parse anthropic malformed returns model not json error`() {
        val malformed = LocalAiProtocolCodec.parseAnthropic("{oops")
        assertTrue(malformed is LocalAiCompletion.Error)
        assertEquals("模型返回不是 JSON", (malformed as LocalAiCompletion.Error).message)
    }

    @Test
    fun `parse anthropic ignores unknown block types`() {
        val text = LocalAiProtocolCodec.parseAnthropic(
            """{"content":[{"type":"thinking","thinking":"hmm"},{"type":"text","text":"hi"}]}"""
        )
        assertTrue(text is LocalAiCompletion.Text)
        assertEquals("hi", (text as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parse anthropic tools carry preceding text`() {
        val tools = LocalAiProtocolCodec.parseAnthropic(
            """{"content":[{"type":"text","text":"pre"},{"type":"tool_use","id":"t1","name":"list_chats","input":{}}]}"""
        )
        assertTrue(tools is LocalAiCompletion.Tools)
        val result = tools as LocalAiCompletion.Tools
        assertEquals("list_chats", result.calls.single().name)
        assertEquals("pre", result.content)
    }

    @Test
    fun `parse responses skips nameless function call`() {
        // 无 name 且无 function 兜底时该调用不计入，文本为空则回落为空串。
        val result = LocalAiProtocolCodec.parseResponses(
            """{"output":[{"type":"function_call","call_id":"c1","arguments":"{}"}]}"""
        )
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `sse visible text keeps whitespace content`() {
        // ifEmpty 只认空串，空白串不回落到 reasoning。
        val mixed = org.json.JSONObject("""{"content":" ","reasoning_content":"r"}""")
        assertEquals(" ", LocalAiProtocolCodec.sseVisibleText(mixed))
    }

    @Test
    fun `parse protocol falls back for chat completions spellings`() {
        assertEquals(LocalAiProtocol.OPENAI_CHAT_COMPLETIONS, LocalAiProtocolCodec.parseProtocol("OPENAI_CHAT_COMPLETIONS"))
        assertEquals(LocalAiProtocol.OPENAI_CHAT_COMPLETIONS, LocalAiProtocolCodec.parseProtocol("chat_completions"))
    }

    @Test
    fun `extra headers keep spaced keys and drop whitespace-only keys`() {
        // 只有值做 trim，键原样保留；全空白键不算有效键。
        val headers = LocalAiProtocolCodec.extraHeaders(
            provider.copy(extraHeadersJson = """{" X ": "  v  ", "   ": "z", "k": " "}""")
        )
        assertEquals(mapOf(" X " to "v"), headers)
    }

    @Test
    fun `toJson passes arrays through and handles empty and null-keyed maps`() {
        val arr = org.json.JSONArray("[1,2]")
        assertTrue(LocalAiProtocolCodec.toJson(arr) === arr)
        assertEquals(0, (LocalAiProtocolCodec.toJson(emptyMap<String, Any>()) as org.json.JSONObject).length())
        assertEquals(0, (LocalAiProtocolCodec.toJson(emptyList<Any>()) as org.json.JSONArray).length())
        val nullKey = LocalAiProtocolCodec.toJson(mapOf(null to "x")) as org.json.JSONObject
        assertEquals("x", nullKey.getString("null"))
    }

    @Test
    fun `sse delta parts keep strings and blank non-strings`() {
        val empty = LocalAiProtocolCodec.sseDeltaParts(null)
        assertEquals("", empty.content)
        assertEquals("", empty.reasoning)
        val mixed = LocalAiProtocolCodec.sseDeltaParts(org.json.JSONObject("""{"content":5,"reasoning_content":"r"}"""))
        assertEquals("", mixed.content)
        assertEquals("r", mixed.reasoning)
        val kept = LocalAiProtocolCodec.sseDeltaParts(org.json.JSONObject("""{"content":"c","reasoning_content":7}"""))
        assertEquals("c", kept.content)
        assertEquals("", kept.reasoning)
    }

    @Test
    fun `parse anthropic empty content yields empty text`() {
        val missing = LocalAiProtocolCodec.parseAnthropic("{}")
        assertTrue(missing is LocalAiCompletion.Text)
        assertEquals("", (missing as LocalAiCompletion.Text).content)
        val unknownOnly = LocalAiProtocolCodec.parseAnthropic(
            """{"content":[{"type":"thinking","thinking":"hmm"}]}"""
        )
        assertTrue(unknownOnly is LocalAiCompletion.Text)
        assertEquals("", (unknownOnly as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parse chat completions falls back to reasoning content for tools`() {
        val payload = """{"choices":[{"message":{"role":"assistant","reasoning_content":"think","tool_calls":[{"id":"c1","function":{"name":"list_chats","arguments":"{}"}}]}}]}"""
        val result = LocalAiProtocolCodec.parseChatCompletions(payload)
        assertTrue(result is LocalAiCompletion.Tools)
        val tools = result as LocalAiCompletion.Tools
        assertEquals("list_chats", tools.calls.single().name)
        assertEquals("think", tools.content)
    }

    @Test
    fun `parse chat completions without message object yields empty text`() {
        val result = LocalAiProtocolCodec.parseChatCompletions("""{"choices":[{}]}""")
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parse chat completions skips tool calls without function object`() {
        val payload = """{"choices":[{"message":{"role":"assistant","content":"hi","tool_calls":[{"id":"c1"},{"id":"c2","function":{"name":"list_chats","arguments":"{}"}}]}}]}"""
        val result = LocalAiProtocolCodec.parseChatCompletions(payload)
        assertTrue(result is LocalAiCompletion.Tools)
        val tools = result as LocalAiCompletion.Tools
        assertEquals(1, tools.calls.size)
        assertEquals("c2", tools.calls.single().id)
        assertEquals("list_chats", tools.calls.single().name)
    }

    @Test
    fun `responses body drops blank assistant content but keeps its tool calls`() {
        val body = LocalAiProtocolCodec.responsesBody(
            provider, listOf(
                AgentChatMessage(
                    role = "assistant",
                    content = "",
                    toolCalls = listOf(AgentToolCall("c1", "list_chats", "{}"))
                )
            ), null, stream = false
        )
        val input = body.getJSONArray("input")
        assertEquals(1, input.length())
        assertEquals("function_call", input.getJSONObject(0).getString("type"))
        assertEquals("c1", input.getJSONObject(0).getString("call_id"))
    }

    @Test
    fun `responses body clamps max output tokens at both bounds`() {
        val low = LocalAiProtocolCodec.responsesBody(provider.copy(maxTokens = 5), emptyList(), null, stream = false)
        assertEquals(16, low.getInt("max_output_tokens"))
        val high = LocalAiProtocolCodec.responsesBody(provider.copy(maxTokens = 999_999), emptyList(), null, stream = false)
        assertEquals(128_000, high.getInt("max_output_tokens"))
    }

    @Test
    fun `parse protocol accepts lowercase full aliases`() {
        assertEquals(LocalAiProtocol.OPENAI_RESPONSES, LocalAiProtocolCodec.parseProtocol("openai_responses"))
        assertEquals(LocalAiProtocol.ANTHROPIC_MESSAGES, LocalAiProtocolCodec.parseProtocol("anthropic_messages"))
    }

    @Test
    fun `parse responses malformed returns model not json error`() {
        val result = LocalAiProtocolCodec.parseResponses("{oops")
        assertTrue(result is LocalAiCompletion.Error)
        assertEquals("模型返回不是 JSON", (result as LocalAiCompletion.Error).message)
    }

    @Test
    fun `parse responses reads root output text without output array`() {
        val result = LocalAiProtocolCodec.parseResponses("""{"output_text":"hi"}""")
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("hi", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parse responses concatenates message output text parts`() {
        val payload = """{"output":[{"type":"message","content":[{"type":"output_text","text":"Hel"},{"type":"output_text","text":"lo"}]}]}"""
        val result = LocalAiProtocolCodec.parseResponses(payload)
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("Hello", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parse sse chat empty payload returns empty stream error`() {
        val deltas = mutableListOf<String>()
        val result = LocalAiProtocolCodec.parseSseChat("") { deltas += it }
        assertTrue(result is LocalAiCompletion.Error)
        assertEquals("empty stream", (result as LocalAiCompletion.Error).message)
        assertTrue(deltas.isEmpty())
    }

    @Test
    fun `parse sse chat assembles streamed tool calls with partial arguments`() {
        val payload = """
            data: {"choices":[{"delta":{"content":"先"}}]}
            data: {"choices":[{"delta":{"content":"查"}}]}
            data: {"choices":[{"delta":{"content":"一下"}}]}
            data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_a","type":"function","function":{"name":"list_chats","arguments":"{\"query\":"}}]}}]}
            data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"a b\"}"}}]}}]}
            data: [DONE]
        """.trimIndent()
        val deltas = mutableListOf<String>()
        val result = LocalAiProtocolCodec.parseSseChat(payload) { deltas += it }
        assertTrue(result is LocalAiCompletion.Tools)
        val tools = result as LocalAiCompletion.Tools
        assertEquals("先查一下", tools.content)
        assertEquals(listOf("先", "查", "一下"), deltas)
        val call = tools.calls.single()
        assertEquals("call_a", call.id)
        assertEquals("list_chats", call.name)
        assertEquals("""{"query":"a b"}""", call.argumentsJson)
    }

    @Test
    fun `parse sse chat returns tools for a pure tool call stream`() {
        val payload = """
            data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_b","type":"function","function":{"name":"get_contacts","arguments":"{}"}}]}}]}
            data: [DONE]
        """.trimIndent()
        val deltas = mutableListOf<String>()
        val result = LocalAiProtocolCodec.parseSseChat(payload) { deltas += it }
        assertTrue(result is LocalAiCompletion.Tools)
        val tools = result as LocalAiCompletion.Tools
        assertEquals("", tools.content)
        assertTrue(deltas.isEmpty(), "纯工具流没有文本增量")
        val call = tools.calls.single()
        assertEquals("call_b", call.id)
        assertEquals("get_contacts", call.name)
        assertEquals("{}", call.argumentsJson)
    }

}
