package com.maodouchat.server.repository

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

// LIKE 转义的 oracle：与生产侧同构（先反斜杠、再 %、再 _，均为字面替换）。
private fun escapeOracle246(input: String): String =
    input.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

class SqlLikePatternFuzzTest {

    @Test
    fun `plainTextPassesThrough`() {
        assertEquals("", escapeLikePattern(""))
        assertEquals("abc123", escapeLikePattern("abc123"))
        assertEquals("hello world", escapeLikePattern("hello world"))
        assertEquals("a-b.c/d", escapeLikePattern("a-b.c/d"))
        assertEquals("中文测试", escapeLikePattern("中文测试"))
    }

    @Test
    fun `eachSpecialIsEscaped`() {
        assertEquals("\\%", escapeLikePattern("%"))
        assertEquals("\\_", escapeLikePattern("_"))
        assertEquals("\\\\", escapeLikePattern("\\"))
        assertEquals("a\\%b\\_c\\\\d", escapeLikePattern("a%b_c\\d"))
    }

    @Test
    fun `backslashIsEscapedBeforePercentAndUnderscore`() {
        // 反斜杠先转义：输入的 \% 不能被读成“已转义的 %”。
        assertEquals("\\\\\\%", escapeLikePattern("\\%"))
        assertEquals("\\\\\\_", escapeLikePattern("\\_"))
        assertEquals("\\%\\_\\\\", escapeLikePattern("%_\\"))
        assertEquals(escapeOracle246("\\%_a"), escapeLikePattern("\\%_a"))
    }

    @Test
    fun `escapingTwiceEscapesIntroducedBackslashes`() {
        assertEquals("\\\\\\%", escapeLikePattern(escapeLikePattern("%")))
        assertEquals("abc", escapeLikePattern(escapeLikePattern("abc")))
        assertNotEquals(escapeLikePattern("%"), escapeLikePattern(escapeLikePattern("%")))
    }
}
