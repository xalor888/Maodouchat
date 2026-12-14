package com.maodouchat.domain.messaging

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.Response
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * P0-20 客户端级回归：Anthropic / OpenAI Responses 在带工具目录时也必须真正流式。
 *
 * 请求编码早已按协议发 `"stream": true`，但 `AgentChatStreamPolicy` 对带工具的
 * Anthropic/Responses 返回 false，且编码器强制 `"stream": false`，于是请求根本没开流，
 * 网关返回的 SSE 被整段当 JSON 解析 → 报错。本组用例断言：请求体带 `"stream":true`、
 * `onDelta` 按真实 chunk 序列逐段到达且顺序正确。
 */
class OpenAiCompatChatStreamProtocolTest {

    private val tools = listOf(
        mapOf<String, Any?>("type" to "function", "function" to mapOf("name" to "get_weather"))
    )

    private fun stubClient(sseBody: String, sawStreamTrue: (String) -> Unit): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val buffer = okio.Buffer()
                request.body?.writeTo(buffer)
                sawStreamTrue(buffer.readUtf8())
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(sseBody.toResponseBody("text/event-stream".toMediaType()))
                    .build()
            }
            .build()

    private fun completeWith(
        provider: LocalAiProvider,
        stub: OkHttpClient,
        onDelta: (String) -> Unit,
    ): LocalAiCompletion = runBlocking {
        var result: LocalAiCompletion? = null
        withTimeout(5_000) {
            withContext(Dispatchers.IO) {
                result = OpenAiCompatChatClient.complete(
                    provider,
                    listOf(AgentChatMessage(role = "user", content = "hi")),
                    tools,
                    onDelta,
                    stub,
                )
            }
        }
        result!!
    }

    @Test
    fun `anthropic protocol with tools streams deltas in order and requests stream true`() {
        val sse = """
            event: message_start
            data: {"type":"message_start","message":{"id":"msg_01","type":"message","role":"assistant","content":[],"model":"claude-sonnet-4-5"}}

            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"流式"}}

            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"回答"}}

            event: message_stop
            data: {"type":"message_stop"}
        """.trimIndent() + "\n"
        var requestJson = ""
        val deltas = mutableListOf<String>()
        val provider = LocalAiProvider(
            id = "p", name = "t", baseUrl = "https://example.test", apiKey = "k",
            model = "m", protocol = LocalAiProtocol.ANTHROPIC_MESSAGES,
        )
        val result = completeWith(provider, stubClient(sse) { requestJson = it }, { deltas += it })
        assertTrue(requestJson.contains("\"stream\":true"), "Anthropic 带工具也必须请求 stream=true：$requestJson")
        assertEquals(listOf("流式", "回答"), deltas, "Anthropic 增量必须逐段按序到达")
        assertTrue(result is LocalAiCompletion.Text, "Anthropic 流式必须产出 Text，实际 $result")
        assertEquals("流式回答", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `responses protocol with tools streams deltas in order and requests stream true`() {
        val sse = """
            event: response.created
            data: {"type":"response.created","response":{"id":"resp_01","object":"response","status":"in_progress","output":[]}}

            event: response.output_text.delta
            data: {"type":"response.output_text.delta","item_id":"msg_01","output_index":0,"content_index":0,"delta":"流式"}

            event: response.output_text.delta
            data: {"type":"response.output_text.delta","item_id":"msg_01","output_index":0,"content_index":0,"delta":"回答"}

            event: response.completed
            data: {"type":"response.completed","response":{"id":"resp_01","object":"response","status":"completed","output":[]}}
        """.trimIndent() + "\n"
        var requestJson = ""
        val deltas = mutableListOf<String>()
        val provider = LocalAiProvider(
            id = "p", name = "t", baseUrl = "https://example.test", apiKey = "k",
            model = "m", protocol = LocalAiProtocol.OPENAI_RESPONSES,
        )
        val result = completeWith(provider, stubClient(sse) { requestJson = it }, { deltas += it })
        assertTrue(requestJson.contains("\"stream\":true"), "Responses 带工具也必须请求 stream=true：$requestJson")
        assertEquals(listOf("流式", "回答"), deltas, "Responses 增量必须逐段按序到达")
        assertTrue(result is LocalAiCompletion.Text, "Responses 流式必须产出 Text，实际 $result")
        assertEquals("流式回答", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `anthropic mid-stream error keeps upstream reason instead of whole-body reparse`() {
        val sse = """
            event: message_start
            data: {"type":"message_start","message":{"id":"msg_02","type":"message","role":"assistant","content":[]}}

            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"部分"}}

            event: error
            data: {"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}
        """.trimIndent() + "\n"
        val deltas = mutableListOf<String>()
        val provider = LocalAiProvider(
            id = "p", name = "t", baseUrl = "https://example.test", apiKey = "k",
            model = "m", protocol = LocalAiProtocol.ANTHROPIC_MESSAGES,
        )
        val result = completeWith(provider, stubClient(sse) {}, { deltas += it })
        assertTrue(result is LocalAiCompletion.Error, "中途错误必须报错，实际 $result")
        val message = (result as LocalAiCompletion.Error).message
        assertTrue(message.contains("Overloaded"), "必须保留上游原因，实际：$message")
        assertTrue(!message.contains("模型返回不是 JSON"), "不许回落整段多行重解析掩盖真实原因：$message")
        assertEquals(listOf("部分"), deltas, "已到达的增量不能丢")
    }

    @Test
    fun `malformed lines do not throw and later valid deltas still arrive`() {
        val sse = """
            data: {oops not json

            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"好"}}

            data: [1,2]

            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"吗"}}

            event: message_stop
            data: {"type":"message_stop"}
        """.trimIndent() + "\n"
        val deltas = mutableListOf<String>()
        val provider = LocalAiProvider(
            id = "p", name = "t", baseUrl = "https://example.test", apiKey = "k",
            model = "m", protocol = LocalAiProtocol.ANTHROPIC_MESSAGES,
        )
        val result = completeWith(provider, stubClient(sse) {}, { deltas += it })
        assertTrue(result is LocalAiCompletion.Text, "畸形行不能中断流，实际 $result")
        assertEquals(listOf("好", "吗"), deltas, "畸形行之后的合法增量必须照常到达")
        assertEquals("好吗", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `interrupted stream keeps already streamed text`() {
        val sse = """
            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"半"}}

            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"段"}}
        """.trimIndent() + "\n"
        val deltas = mutableListOf<String>()
        val provider = LocalAiProvider(
            id = "p", name = "t", baseUrl = "https://example.test", apiKey = "k",
            model = "m", protocol = LocalAiProtocol.ANTHROPIC_MESSAGES,
        )
        val result = completeWith(provider, stubClient(sse) {}, { deltas += it })
        assertTrue(result is LocalAiCompletion.Text, "中断流不能报错，实际 $result")
        assertEquals(listOf("半", "段"), deltas)
        assertEquals("半段", (result as LocalAiCompletion.Text).content)
    }

    @Test
    fun `unknown event types are ignored without dropping deltas`() {
        val sse = """
            event: something_unknown
            data: {"type":"something_unknown","payload":123}

            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"正"}}

            event: another_unknown
            data: {"type":"another_unknown"}

            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"常"}}

            event: message_stop
            data: {"type":"message_stop"}
        """.trimIndent() + "\n"
        val deltas = mutableListOf<String>()
        val provider = LocalAiProvider(
            id = "p", name = "t", baseUrl = "https://example.test", apiKey = "k",
            model = "m", protocol = LocalAiProtocol.ANTHROPIC_MESSAGES,
        )
        val result = completeWith(provider, stubClient(sse) {}, { deltas += it })
        assertTrue(result is LocalAiCompletion.Text, "未知事件不能中断流，实际 $result")
        assertEquals(listOf("正", "常"), deltas, "未知事件之间的增量必须照常到达")
    }

    @Test
    fun `empty delta does not throw and does not produce phantom callbacks`() {
        val sse = """
            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":""}}

            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"实"}}

            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":""}}

            event: message_stop
            data: {"type":"message_stop"}
        """.trimIndent() + "\n"
        val deltas = mutableListOf<String>()
        val provider = LocalAiProvider(
            id = "p", name = "t", baseUrl = "https://example.test", apiKey = "k",
            model = "m", protocol = LocalAiProtocol.ANTHROPIC_MESSAGES,
        )
        val result = completeWith(provider, stubClient(sse) {}, { deltas += it })
        assertTrue(result is LocalAiCompletion.Text, "空 delta 不能报错，实际 $result")
        assertEquals(listOf("实"), deltas, "空 delta 不产生回调，非空增量照常到达")
        assertEquals("实", (result as LocalAiCompletion.Text).content)
    }
}
