package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * P0-20：SSE 解析必须认得 Anthropic Messages 与 OpenAI Responses 的流事件。
 *
 * 请求编码早已按协议发了 `"stream": true`，但解析器只认 Chat Completions 的
 * `choices[0].delta`，于是这两类 provider 的每个 `data:` 帧都被当成空增量，
 * 最后返回 `empty stream`，流式 100% 失败。
 */
class LocalAiSseProtocolStreamTest {

    @Test
    fun `anthropic content block deltas stream text and stop at message_stop`() {
        val deltas = mutableListOf<String>()
        val payload = """
            event: message_start
            data: {"type":"message_start","message":{"id":"msg_01","type":"message","role":"assistant","content":[],"model":"claude-sonnet-4-5","stop_reason":null,"stop_sequence":null,"usage":{"input_tokens":12,"output_tokens":1}}}

            event: content_block_start
            data: {"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}

            event: ping
            data: {"type":"ping"}

            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"流式"}}

            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"回答"}}

            event: content_block_stop
            data: {"type":"content_block_stop","index":0}

            event: message_delta
            data: {"type":"message_delta","delta":{"stop_reason":"end_turn","stop_sequence":null},"usage":{"output_tokens":5}}

            event: message_stop
            data: {"type":"message_stop"}
        """.trimIndent()
        val result = LocalAiSseCodec.parseSseChat(payload) { deltas += it }
        assertEquals(listOf("流式", "回答"), deltas)
        assertEquals(LocalAiCompletion.Text("流式回答"), result)
    }

    @Test
    fun `responses output text deltas stream text and stop at response_completed`() {
        val deltas = mutableListOf<String>()
        val payload = """
            event: response.created
            data: {"type":"response.created","response":{"id":"resp_01","object":"response","status":"in_progress","model":"gpt-5-mini","output":[]}}

            event: response.in_progress
            data: {"type":"response.in_progress","response":{"id":"resp_01","object":"response","status":"in_progress","output":[]}}

            event: response.output_item.added
            data: {"type":"response.output_item.added","output_index":0,"item":{"id":"msg_01","type":"message","status":"in_progress","role":"assistant","content":[]}}

            event: response.content_part.added
            data: {"type":"response.content_part.added","item_id":"msg_01","output_index":0,"content_index":0,"part":{"type":"output_text","text":"","annotations":[]}}

            event: response.output_text.delta
            data: {"type":"response.output_text.delta","item_id":"msg_01","output_index":0,"content_index":0,"delta":"流式"}

            event: response.output_text.delta
            data: {"type":"response.output_text.delta","item_id":"msg_01","output_index":0,"content_index":0,"delta":"回答"}

            event: response.output_text.done
            data: {"type":"response.output_text.done","item_id":"msg_01","output_index":0,"content_index":0,"text":"流式回答"}

            event: response.content_part.done
            data: {"type":"response.content_part.done","item_id":"msg_01","output_index":0,"content_index":0,"part":{"type":"output_text","text":"流式回答","annotations":[]}}

            event: response.output_item.done
            data: {"type":"response.output_item.done","output_index":0,"item":{"id":"msg_01","type":"message","status":"completed","role":"assistant","content":[{"type":"output_text","text":"流式回答","annotations":[]}]}}

            event: response.completed
            data: {"type":"response.completed","response":{"id":"resp_01","object":"response","status":"completed","output":[{"id":"msg_01","type":"message","status":"completed","role":"assistant","content":[{"type":"output_text","text":"流式回答"}]}]}}
        """.trimIndent()
        val result = LocalAiSseCodec.parseSseChat(payload) { deltas += it }
        assertEquals(listOf("流式", "回答"), deltas)
        assertEquals(LocalAiCompletion.Text("流式回答"), result)
    }

    @Test
    fun `anthropic tool_use content block assembles one tool call from input_json_delta`() {
        val deltas = mutableListOf<String>()
        val payload = """
            event: message_start
            data: {"type":"message_start","message":{"id":"msg_02","type":"message","role":"assistant","content":[],"model":"claude-sonnet-4-5"}}

            event: content_block_start
            data: {"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"toolu_01","name":"get_weather","input":{}}}

            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"{\"location\":"}}

            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"\"Paris\"}"}}

            event: content_block_stop
            data: {"type":"content_block_stop","index":0}

            event: message_delta
            data: {"type":"message_delta","delta":{"stop_reason":"tool_use","stop_sequence":null},"usage":{"output_tokens":20}}

            event: message_stop
            data: {"type":"message_stop"}
        """.trimIndent()
        val result = LocalAiSseCodec.parseSseChat(payload) { deltas += it }
        assertEquals(emptyList(), deltas)
        assertTrue(result is LocalAiCompletion.Tools, "工具块必须产出 Tools，实际 $result")
        val call = (result as LocalAiCompletion.Tools).calls.single()
        assertEquals("toolu_01", call.id)
        assertEquals("get_weather", call.name)
        assertEquals("""{"location":"Paris"}""", call.argumentsJson)
    }

    @Test
    fun `responses function call item replaces streamed argument fragments`() {
        val deltas = mutableListOf<String>()
        val payload = """
            event: response.created
            data: {"type":"response.created","response":{"id":"resp_02","object":"response","status":"in_progress","output":[]}}

            event: response.output_item.added
            data: {"type":"response.output_item.added","output_index":0,"item":{"id":"fc_01","type":"function_call","status":"in_progress","call_id":"call_abc","name":"get_weather","arguments":""}}

            event: response.function_call_arguments.delta
            data: {"type":"response.function_call_arguments.delta","item_id":"fc_01","output_index":0,"delta":"{\"location\":"}

            event: response.function_call_arguments.delta
            data: {"type":"response.function_call_arguments.delta","item_id":"fc_01","output_index":0,"delta":"\"Paris\"}"}

            event: response.function_call_arguments.done
            data: {"type":"response.function_call_arguments.done","item_id":"fc_01","output_index":0,"arguments":"{\"location\":\"Paris\"}"}

            event: response.output_item.done
            data: {"type":"response.output_item.done","output_index":0,"item":{"id":"fc_01","type":"function_call","status":"completed","call_id":"call_abc","name":"get_weather","arguments":"{\"location\":\"Paris\"}"}}

            event: response.completed
            data: {"type":"response.completed","response":{"id":"resp_02","object":"response","status":"completed","output":[{"id":"fc_01","type":"function_call","status":"completed","call_id":"call_abc","name":"get_weather","arguments":"{\"location\":\"Paris\"}"}]}}
        """.trimIndent()
        val result = LocalAiSseCodec.parseSseChat(payload) { deltas += it }
        assertEquals(emptyList(), deltas)
        assertTrue(result is LocalAiCompletion.Tools, "工具项必须产出 Tools，实际 $result")
        val call = (result as LocalAiCompletion.Tools).calls.single()
        assertEquals("call_abc", call.id)
        assertEquals("get_weather", call.name)
        assertEquals("""{"location":"Paris"}""", call.argumentsJson)
    }

    @Test
    fun `openai chat completions fixture keeps its existing delta semantics`() {
        val deltas = mutableListOf<String>()
        val payload = """
            data: {"id":"chatcmpl-1","object":"chat.completion.chunk","created":1,"model":"gpt-4o-mini","choices":[{"index":0,"delta":{"role":"assistant","content":""},"finish_reason":null}]}

            data: {"id":"chatcmpl-1","object":"chat.completion.chunk","created":1,"model":"gpt-4o-mini","choices":[{"index":0,"delta":{"content":"流式"},"finish_reason":null}]}

            data: {"id":"chatcmpl-1","object":"chat.completion.chunk","created":1,"model":"gpt-4o-mini","choices":[{"index":0,"delta":{"content":"回答"},"finish_reason":null}]}

            data: {"id":"chatcmpl-1","object":"chat.completion.chunk","created":1,"model":"gpt-4o-mini","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

            data: [DONE]
        """.trimIndent()
        val result = LocalAiSseCodec.parseSseChat(payload) { deltas += it }
        assertEquals(listOf("流式", "回答"), deltas)
        assertEquals(LocalAiCompletion.Text("流式回答"), result)
    }

    @Test
    fun `responses failed event surfaces the upstream reason instead of empty stream`() {
        val deltas = mutableListOf<String>()
        val payload = """
            event: response.created
            data: {"type":"response.created","response":{"id":"resp_03","object":"response","status":"in_progress","output":[]}}

            event: response.failed
            data: {"type":"response.failed","response":{"id":"resp_03","object":"response","status":"failed","error":{"code":"rate_limit_exceeded","message":"Rate limit reached for model"}}}
        """.trimIndent()
        val result = LocalAiSseCodec.parseSseChat(payload) { deltas += it }
        assertEquals(emptyList(), deltas)
        assertTrue(result is LocalAiCompletion.Error, "上游失败必须报错，实际 $result")
        val message = (result as LocalAiCompletion.Error).message
        assertTrue(message.contains("Rate limit"), "错误原因不能被吞掉：$message")
        assertTrue(!message.contains("empty stream"), "不能退化成 empty stream：$message")
    }
}
