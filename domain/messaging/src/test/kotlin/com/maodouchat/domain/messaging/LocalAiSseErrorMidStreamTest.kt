package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 流式响应中途带错误对象时，不能把已经流出来的内容判成「empty stream」。
 *
 * 现场：上游先发若干 `data:` 增量，再发 `{"error":{"message":"rate limited"}}`。
 * 旧实现只找 `choices[0].delta`，错误帧被当成空增量跳过；如果一条可见增量都没有，
 * 最后返回 `Error("empty stream")`——用户看到「模型请求失败」，真正原因（限流）
 * 完全丢失，重试分类也会从「可重试」误判成「未知」。
 */
class LocalAiSseErrorMidStreamTest {

    @Test
    fun `error frame after partial content keeps the partial text`() {
        val deltas = mutableListOf<String>()
        val payload = """
            data: {"choices":[{"delta":{"content":"部分回答"}}]}
            data: {"error":{"message":"rate limited","type":"rate_limit"}}
            data: [DONE]
        """.trimIndent()
        val result = LocalAiSseCodec.parseSseChat(payload) { deltas += it }
        assertEquals(listOf("部分回答"), deltas)
        assertTrue(result is LocalAiCompletion.Error, "中途错误必须报错，不能当成功：$result")
        assertTrue(
            (result as LocalAiCompletion.Error).message.contains("rate", ignoreCase = true),
            "错误原因不能被吞掉：${result.message}"
        )
    }

    @Test
    fun `error frame before any content surfaces the upstream reason`() {
        val payload = """
            data: {"error":{"message":"overloaded_error","type":"overloaded"}}
            data: [DONE]
        """.trimIndent()
        val result = LocalAiSseCodec.parseSseChat(payload) {}
        assertTrue(result is LocalAiCompletion.Error)
        val message = (result as LocalAiCompletion.Error).message
        assertTrue(message.contains("overloaded"), "必须是上游原因而不是 empty stream：$message")
        assertTrue(!message.contains("empty stream"), "不能退化成 empty stream：$message")
    }

    @Test
    fun `anthropic style error event is surfaced`() {
        val payload = """
            event: error
            data: {"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}
        """.trimIndent()
        val result = LocalAiSseCodec.parseSseChat(payload) {}
        assertTrue(result is LocalAiCompletion.Error)
        assertTrue((result as LocalAiCompletion.Error).message.contains("Overloaded"))
    }

    @Test
    fun `plain stream without errors still returns text`() {
        val deltas = mutableListOf<String>()
        val payload = """
            data: {"choices":[{"delta":{"content":"你"}}]}
            data: {"choices":[{"delta":{"content":"好"}}]}
            data: [DONE]
        """.trimIndent()
        val result = LocalAiSseCodec.parseSseChat(payload) { deltas += it }
        assertEquals(LocalAiCompletion.Text("你好"), result)
        assertEquals(listOf("你", "好"), deltas)
    }
}
