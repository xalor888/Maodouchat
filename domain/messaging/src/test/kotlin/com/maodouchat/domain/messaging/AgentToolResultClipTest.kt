package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// 工具返回超大文本时必须截断，且截断本身要可见：
// 模型侧 6,000 上限、UI 落盘 500 上限，两处都要在结果开头写明
// 「原文多少字符、只保留了前多少」。此前两处都是静默 take()，
// 模型和用户都看不出结果被砍过。
class AgentToolResultClipTest {

    private val oneMb = "a".repeat(1 shl 20)
    private val tenMb = "b".repeat(10 shl 20)

    @Test
    fun `model-facing result from one megabyte is capped and announced`() {
        val clipped = AgentToolHostPolicy.truncateResult(oneMb)

        assertTrue(clipped.length <= AgentToolPolicy.MAX_TOOL_RESULT_CHARS)
        assertTrue(clipped.startsWith(AgentToolResultClip.TRUNCATION_PREFIX))
        assertTrue(clipped.contains((1 shl 20).toString()))
        assertTrue(clipped.contains("仅保留前"))
    }

    @Test
    fun `model-facing result from ten megabytes stays within budget`() {
        val clipped = AgentToolHostPolicy.truncateResult(tenMb)

        assertTrue(clipped.length <= AgentToolPolicy.MAX_TOOL_RESULT_CHARS)
        assertTrue(clipped.startsWith(AgentToolResultClip.TRUNCATION_PREFIX))
        assertTrue(clipped.contains((10 shl 20).toString()))
    }

    @Test
    fun `ui-facing stored result from ten megabytes announces truncation in first eighty chars`() {
        val stored = AgentServiceMessagePolicy.toolResultStored(tenMb)

        assertTrue(stored.length <= AgentServiceMessagePolicy.MAX_STORED_TOOL_RESULT_CHARS)
        // AgentToolStatusCard only renders message.content.take(80).
        assertTrue(stored.take(80).startsWith(AgentToolResultClip.TRUNCATION_PREFIX))
        assertTrue(stored.take(80).contains((10 shl 20).toString()))
    }

    @Test
    fun `short results pass through untouched`() {
        assertEquals("ok", AgentToolHostPolicy.truncateResult("ok"))
        assertEquals("ok", AgentServiceMessagePolicy.toolResultStored("ok"))
        assertEquals("", AgentToolHostPolicy.truncateResult(""))
        assertEquals("", AgentServiceMessagePolicy.toolResultStored(""))
        assertFalse(AgentToolResultClip.isTruncated("ok"))
    }

    @Test
    fun `exactly-at-limit results are not marked truncated`() {
        val atLimit = "a".repeat(AgentToolPolicy.MAX_TOOL_RESULT_CHARS)
        assertEquals(atLimit, AgentToolHostPolicy.truncateResult(atLimit))
        assertFalse(AgentToolResultClip.isTruncated(atLimit))
    }

    @Test
    fun `surrogate pair straddling the cut is never split`() {
        // 切点原本会落在高位代理之后。
        val prefix = "a".repeat(AgentToolPolicy.MAX_TOOL_RESULT_CHARS - 1)
        val clipped = AgentToolHostPolicy.truncateResult(prefix + "\uD83D\uDE00" + "tail")

        assertTrue(clipped.length <= AgentToolPolicy.MAX_TOOL_RESULT_CHARS)
        assertTrue(AgentToolResultClip.isTruncated(clipped))
        assertNoLoneSurrogate(clipped.substringAfter('\n'))
    }

    @Test
    fun `ui-facing clip also never splits a surrogate pair`() {
        val text = "a".repeat(AgentServiceMessagePolicy.MAX_STORED_TOOL_RESULT_CHARS - 1) +
            "\uD83D\uDE00" + "tail"
        val stored = AgentServiceMessagePolicy.toolResultStored(text)

        assertTrue(stored.length <= AgentServiceMessagePolicy.MAX_STORED_TOOL_RESULT_CHARS)
        assertTrue(AgentToolResultClip.isTruncated(stored))
        assertNoLoneSurrogate(stored.substringAfter(']'))
    }

    private fun assertNoLoneSurrogate(text: String) {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (Character.isHighSurrogate(c)) {
                assertTrue(
                    i + 1 < text.length && Character.isLowSurrogate(text[i + 1]),
                    "lone high surrogate at $i"
                )
                i += 2
            } else {
                assertFalse(Character.isLowSurrogate(c), "lone low surrogate at $i")
                i++
            }
        }
    }
}
