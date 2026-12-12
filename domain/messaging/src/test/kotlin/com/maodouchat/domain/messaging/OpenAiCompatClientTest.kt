package com.maodouchat.domain.messaging

import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.BufferedSource
import okio.buffer
import okio.source
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test

class OpenAiCompatClientTest {

    @Test
    fun `parseNonStream reads assistant text`() {
        val payload = """
            {"choices":[{"message":{"role":"assistant","content":"hello"}}]}
        """.trimIndent()
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("hello", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parseNonStream reads tool calls`() {
        val payload = """
            {"choices":[{"message":{"content":"","tool_calls":[
              {"id":"call_1","function":{"name":"list_chats","arguments":"{}"}}
            ]}}]}
        """.trimIndent()
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Tools)
        val tools = result as LocalAiCompletion.Tools
        assertEquals("list_chats", tools.calls.single().name)
        assertEquals("call_1", tools.calls.single().id)
    }

    @Test
    fun `parseNonStream rejects empty payload`() {
        val result = OpenAiCompatClient.parseNonStream("not-json")
        assertTrue(result is LocalAiCompletion.Error)
    }

    @Test
    fun `parseNonStream rejects choices-less payload`() {
        val result = OpenAiCompatClient.parseNonStream("{}")
        assertTrue(result is LocalAiCompletion.Error)
        assertEquals("模型没有 choices", (result as LocalAiCompletion.Error).message)
    }

    @Test
    fun `parseNonStream falls back to reasoning_content`() {
        val payload = """{"choices":[{"message":{"content":"","reasoning_content":"thinking out loud"}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("thinking out loud", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parseNonStream generates id for tool call without id`() {
        val payload = """{"choices":[{"message":{"content":"","tool_calls":[{"function":{"name":"list_chats","arguments":"{}"}}]}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Tools)
        val call = (result as LocalAiCompletion.Tools).calls.single()
        assertEquals("list_chats", call.name)
        assertTrue(call.id.startsWith("call_"))
    }

    @Test
    fun `parseNonStream drops tool call without function`() {
        val payload = """{"choices":[{"message":{"content":"hi","tool_calls":[{}]}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("hi", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parseNonStream carries content alongside tool calls`() {
        val payload = """{"choices":[{"message":{"content":"working on it","tool_calls":[{"id":"c1","function":{"name":"list_chats","arguments":"{}"}}]}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Tools)
        assertEquals("working on it", (result as LocalAiCompletion.Tools).content)
    }

    @Test
    fun `parseNonStream rejects empty choices array`() {
        val result = OpenAiCompatClient.parseNonStream("""{"choices":[]}""")
        assertTrue(result is LocalAiCompletion.Error)
        assertEquals("模型没有 choices", (result as LocalAiCompletion.Error).message)
    }

    @Test
    fun `parseNonStream reads empty text for choice without message`() {
        val result = OpenAiCompatClient.parseNonStream("""{"choices":[{}]}""")
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parseNonStream treats null content as empty text`() {
        val result = OpenAiCompatClient.parseNonStream("""{"choices":[{"message":{"content":null}}]}""")
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parseNonStream ignores empty tool_calls array`() {
        val payload = """{"choices":[{"message":{"content":"hi","tool_calls":[]}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("hi", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parseNonStream keeps multiple tool calls in order`() {
        val payload = """{"choices":[{"message":{"content":"","tool_calls":[
          {"id":"c1","function":{"name":"list_chats","arguments":"{}"}},
          {"id":"c2","function":{"name":"search_messages","arguments":"{}"}}
        ]}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Tools)
        val calls = (result as LocalAiCompletion.Tools).calls
        assertEquals(listOf("list_chats", "search_messages"), calls.map { it.name })
        assertEquals(listOf("c1", "c2"), calls.map { it.id })
    }

    @Test
    fun `parseNonStream reports exact message for non-JSON payload`() {
        val result = OpenAiCompatClient.parseNonStream("not-json")
        assertTrue(result is LocalAiCompletion.Error)
        assertEquals("模型返回不是 JSON", (result as LocalAiCompletion.Error).message)
    }

    @Test
    fun `parseNonStream prefers content over reasoning_content`() {
        val payload = """{"choices":[{"message":{"content":"answer","reasoning_content":"thinking"}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("answer", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parseNonStream reads reasoning_content without content key`() {
        val payload = """{"choices":[{"message":{"reasoning_content":"only reasoning"}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("only reasoning", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parseNonStream keeps tool call with blank function name`() {
        val payload = """{"choices":[{"message":{"content":"","tool_calls":[{"id":"c1","function":{}}]}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Tools)
        val call = (result as LocalAiCompletion.Tools).calls.single()
        assertEquals("c1", call.id)
        assertEquals("", call.name)
    }

    @Test
    fun `parseNonStream reads only the first choice`() {
        val payload = """{"choices":[
          {"message":{"content":"first"}},
          {"message":{"content":"second"}}
        ]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("first", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parseNonStream rejects JSON array payload`() {
        val result = OpenAiCompatClient.parseNonStream("""[{"choices":[]}]""")
        assertTrue(result is LocalAiCompletion.Error)
        assertEquals("模型返回不是 JSON", (result as LocalAiCompletion.Error).message)
    }

    @Test
    fun `parseNonStream rejects non-array choices`() {
        val result = OpenAiCompatClient.parseNonStream("""{"choices":{"message":{"content":"hi"}}}""")
        assertTrue(result is LocalAiCompletion.Error)
        assertEquals("模型没有 choices", (result as LocalAiCompletion.Error).message)
    }

    @Test
    fun `parseNonStream rejects non-object first choice`() {
        val result = OpenAiCompatClient.parseNonStream("""{"choices":["hello"]}""")
        assertTrue(result is LocalAiCompletion.Error)
        assertEquals("模型没有 choices", (result as LocalAiCompletion.Error).message)
    }

    @Test
    fun `parseNonStream reads empty text for null message`() {
        val result = OpenAiCompatClient.parseNonStream("""{"choices":[{"message":null}]}""")
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parseNonStream keeps empty arguments for tool call without arguments`() {
        val payload = """{"choices":[{"message":{"content":"","tool_calls":[{"id":"c9","function":{"name":"list_chats"}}]}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Tools)
        val call = (result as LocalAiCompletion.Tools).calls.single()
        assertEquals("c9", call.id)
        assertEquals("list_chats", call.name)
        assertEquals("", call.argumentsJson)
    }

    @Test
    fun `parseNonStream skips non-object tool call entries`() {
        val payload = """{"choices":[{"message":{"content":"","tool_calls":["junk",{"id":"c1","function":{"name":"list_chats","arguments":"{}"}}]}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Tools)
        val call = (result as LocalAiCompletion.Tools).calls.single()
        assertEquals("c1", call.id)
        assertEquals("list_chats", call.name)
    }

    @Test
    fun `parseNonStream falls back to text when every tool entry lacks a function`() {
        val payload = """{"choices":[{"message":{"content":"done","tool_calls":[{},{"id":"c1"}]}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("done", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parseNonStream keeps tool arguments verbatim`() {
        val payload = """{"choices":[{"message":{"content":"","tool_calls":[{"id":"c1","function":{"name":"list_chats","arguments":"{\"query\":\"a b\",\"n\":3}"}}]}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Tools)
        assertEquals("""{"query":"a b","n":3}""", (result as LocalAiCompletion.Tools).calls.single().argumentsJson)
    }

    @Test
    fun `parseNonStream reads first choice even when it has no message`() {
        val payload = """{"choices":[{},{"message":{"content":"second"}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parseNonStream ignores non-string reasoning when content is present`() {
        val payload = """{"choices":[{"message":{"content":"hi","reasoning_content":123}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("hi", (result as LocalAiCompletion.Text).content)
    }


    @Test
    fun `parseNonStream generates id for tool call with blank id`() {
        val payload = """{"choices":[{"message":{"content":"","tool_calls":[{"id":"","function":{"name":"list_chats","arguments":"{}"}}]}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Tools)
        val call = (result as LocalAiCompletion.Tools).calls.single()
        assertEquals("list_chats", call.name)
        assertTrue(call.id.startsWith("call_"))
    }

    @Test
    fun `parseNonStream tools content falls back to reasoning_content`() {
        val payload = """{"choices":[{"message":{"content":"","reasoning_content":"thinking","tool_calls":[{"id":"c1","function":{"name":"list_chats","arguments":"{}"}}]}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Tools)
        assertEquals("thinking", (result as LocalAiCompletion.Tools).content)
    }

    @Test
    fun `parseNonStream first choice tools win over second choice text`() {
        val payload = """{"choices":[
          {"message":{"content":"","tool_calls":[{"id":"c1","function":{"name":"list_chats","arguments":"{}"}}]}},
          {"message":{"content":"second"}}
        ]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Tools)
        assertEquals("list_chats", (result as LocalAiCompletion.Tools).calls.single().name)
    }

    @Test
    fun `parseNonStream non-string reasoning without content yields empty text`() {
        val result = OpenAiCompatClient.parseNonStream("""{"choices":[{"message":{"reasoning_content":123}}]}""")
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parseNonStream non-array tool calls fall back to text`() {
        val payload = """{"choices":[{"message":{"content":"hi","tool_calls":"x"}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("hi", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parseNonStream null content falls back to reasoning`() {
        val payload = """{"choices":[{"message":{"content":null,"reasoning_content":"thinking"}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("thinking", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parseNonStream tools keep non-empty content`() {
        val payload = """{"choices":[{"message":{"content":"hello","tool_calls":[{"id":"c1","function":{"name":"list_chats","arguments":"{}"}}]}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Tools)
        val tools = result as LocalAiCompletion.Tools
        assertEquals("hello", tools.content)
        assertEquals("list_chats", tools.calls.single().name)
    }

    @Test
    fun `parseNonStream empty message object yields empty text`() {
        val result = OpenAiCompatClient.parseNonStream("""{"choices":[{"message":{}}]}""")
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parseNonStream empty string content alone yields empty text`() {
        val result = OpenAiCompatClient.parseNonStream("""{"choices":[{"message":{"content":""}}]}""")
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parseNonStream tools content prefers content over reasoning`() {
        val payload = """{"choices":[{"message":{"content":"hi","reasoning_content":"thinking","tool_calls":[{"id":"c1","function":{"name":"list_chats","arguments":"{}"}}]}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Tools)
        assertEquals("hi", (result as LocalAiCompletion.Tools).content)
    }

    @Test
    fun `parseNonStream reads whitespace-only content as text`() {
        val result = OpenAiCompatClient.parseNonStream("""{"choices":[{"message":{"content":" "}}]}""")
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals(" ", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parseNonStream skips tool call with null function`() {
        val payload = """{"choices":[{"message":{"content":"hi","tool_calls":[{"id":"c1","function":null}]}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("hi", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parseNonStream skips null tool call entries`() {
        val payload = """{"choices":[{"message":{"content":"","tool_calls":[null,{"id":"c1","function":{"name":"list_chats","arguments":"{}"}}]}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Tools)
        val call = (result as LocalAiCompletion.Tools).calls.single()
        assertEquals("c1", call.id)
        assertEquals("list_chats", call.name)
    }

    @Test
    fun `parseNonStream ignores second choice tools when first choice has text`() {
        val payload = """{"choices":[
          {"message":{"content":"first"}},
          {"message":{"content":"","tool_calls":[{"id":"c1","function":{"name":"list_chats","arguments":"{}"}}]}}
        ]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("first", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parseNonStream generates id for whitespace-only tool call id`() {
        val payload = """{"choices":[{"message":{"content":"","tool_calls":[{"id":" ","function":{"name":"list_chats","arguments":"{}"}}]}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Tools)
        val call = (result as LocalAiCompletion.Tools).calls.single()
        assertEquals("list_chats", call.name)
        assertTrue(call.id.startsWith("call_"))
    }

    @Test
    fun `parseNonStream keeps explicit tool call id with name and arguments`() {
        val payload = """{"choices":[{"message":{"content":"hi","tool_calls":[{"id":"call_abc","function":{"name":"list_chats","arguments":"{}"}}]}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Tools)
        val tools = result as LocalAiCompletion.Tools
        assertEquals("hi", tools.content)
        assertEquals("call_abc", tools.calls.single().id)
        assertEquals("list_chats", tools.calls.single().name)
        assertEquals("{}", tools.calls.single().argumentsJson)
    }

    @Test
    fun `parseNonStream non-string content falls back to reasoning`() {
        val payload = """{"choices":[{"message":{"content":123,"reasoning_content":"deep"}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("deep", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parseNonStream generated id still carries content`() {
        val payload = """{"choices":[{"message":{"content":"hello","tool_calls":[{"id":"","function":{"name":"list_chats","arguments":"{}"}}]}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Tools)
        val tools = result as LocalAiCompletion.Tools
        assertEquals("hello", tools.content)
        assertTrue(tools.calls.single().id.startsWith("call_"))
    }

    @Test
    fun `parseNonStream rejects null choices`() {
        val result = OpenAiCompatClient.parseNonStream("""{"choices":null}""")
        assertTrue(result is LocalAiCompletion.Error)
        assertEquals("模型没有 choices", (result as LocalAiCompletion.Error).message)
    }

    @Test
    fun `parseNonStream tools with blank content yield empty content`() {
        val payload = """{"choices":[{"message":{"content":"","tool_calls":[{"id":"call_9","function":{"name":"list_chats","arguments":"{}"}}]}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Tools)
        val tools = result as LocalAiCompletion.Tools
        assertEquals("", tools.content)
        assertEquals("call_9", tools.calls.single().id)
    }

    @Test
    fun `parseNonStream keeps only the valid call beside a null function entry`() {
        val payload = """{"choices":[{"message":{"content":"","tool_calls":[
          {"id":"c1","function":{"name":"list_chats","arguments":"{}"}},
          {"id":"c2","function":null}
        ]}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Tools)
        val call = (result as LocalAiCompletion.Tools).calls.single()
        assertEquals("list_chats", call.name)
        assertEquals("c1", call.id)
    }

    @Test
    fun `parseNonStream null tool calls falls back to text`() {
        val payload = """{"choices":[{"message":{"content":"hi","tool_calls":null}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("hi", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `parseNonStream generates id for tool call with null id`() {
        val payload = """{"choices":[{"message":{"content":"","tool_calls":[
          {"id":null,"function":{"name":"list_chats","arguments":"{}"}}
        ]}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Tools)
        val call = (result as LocalAiCompletion.Tools).calls.single()
        assertEquals("list_chats", call.name)
        assertTrue(call.id.startsWith("call_"))
    }

    @Test
    fun `parseNonStream tool call with null arguments yields empty arguments`() {
        val payload = """{"choices":[{"message":{"content":"","tool_calls":[
          {"id":"c1","function":{"name":"list_chats","arguments":null}}
        ]}}]}"""
        val result = OpenAiCompatClient.parseNonStream(payload)
        assertTrue(result is LocalAiCompletion.Tools)
        val call = (result as LocalAiCompletion.Tools).calls.single()
        assertEquals("", call.argumentsJson)
    }

    @Test
    fun `parseNonStream string message yields empty text`() {
        val result = OpenAiCompatClient.parseNonStream("""{"choices":[{"message":"hi"}]}""")
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `transcribeAudio decodes base64 and reads text from stubbed response`() = runBlocking {
        val provider = LocalAiProvider(
            id = "p",
            name = "t",
            baseUrl = "https://example.test/v1",
            apiKey = "k",
            model = "m"
        )
        val stub = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("""{"text":"你好"}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val audio = java.util.Base64.getEncoder().encodeToString("fake-audio".toByteArray())
        val result = OpenAiCompatAudioClient.transcribeAudio(provider, audio, "audio/mpeg", stub)
        assertTrue(result is LocalAiCompletion.Text)
        assertEquals("你好", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `sse first text delta arrives while later chunks are still pending`() = runBlocking {
        val provider = LocalAiProvider(
            id = "p",
            name = "t",
            baseUrl = "https://example.test/v1",
            apiKey = "k",
            model = "m",
        )
        val firstLine = """data: {"choices":[{"delta":{"content":"你"}}]}""" + "\n"
        val slowTail = "data: {\"choices\":[{\"delta\":{\"content\":\"好\"}}]}\n\ndata: [DONE]\n\n"
        val opening = AtomicLong(-1)
        var sawStreamTrue = false
        val body = object : okhttp3.ResponseBody() {
            override fun contentType() = "text/event-stream".toMediaType()
            override fun contentLength() = -1L
            override fun source(): BufferedSource = (
                (
                    object : java.io.InputStream() {
                        private var step = 0

                        override fun read(): Int = throw UnsupportedOperationException("read one")

                        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                            return when (step) {
                                0 -> {
                                    step = 1
                                    val bytes = firstLine.toByteArray()
                                    bytes.copyInto(buffer, offset)
                                    bytes.size
                                }
                                1 -> {
                                    step = 2
                                    Thread.sleep(80)
                                    0
                                }
                                2 -> {
                                    step = 3
                                    val bytes = slowTail.toByteArray()
                                    bytes.copyInto(buffer, offset)
                                    bytes.size
                                }
                                else -> -1
                            }
                        }
                    }
                )
                ).source().buffer()
        }
        val stub = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val requestJson = request.body?.let { b ->
                    val buffer = okio.Buffer()
                    b.writeTo(buffer)
                    buffer.readUtf8()
                }
                sawStreamTrue = requestJson?.contains("\"stream\":true") == true
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body)
                    .build()
            }
            .build()
        val start = System.nanoTime()
        val first = withTimeout(2_000) {
            kotlinx.coroutines.coroutineScope {
                val job = launch(Dispatchers.IO) {
                    OpenAiCompatChatClient.complete(provider, emptyList(), null, { delta ->
                        opening.compareAndSet(-1, System.nanoTime())
                    }, stub)
                }
                withContext(Dispatchers.IO) {
                    while (opening.get() < 0) delay(1)
                }
                job.join()
                opening.get()
            }
        }
        val deltaMs = (first - start) / 1_000_000
        assertTrue(deltaMs < 70, "第一个增量必须在后续段 delay 前到达，实际=${deltaMs}ms")
        assertTrue(sawStreamTrue, "带工具也必须请求 stream=true（否则读不到增量）")
    }

}
