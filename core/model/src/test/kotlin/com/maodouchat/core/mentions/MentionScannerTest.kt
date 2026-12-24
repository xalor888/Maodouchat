package com.maodouchat.core.mentions

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MentionScannerTest {

    @Test
    fun `scan returns ranges covering the at sign and the handle`() {
        val text = "hi @Alice and @bob"
        val matches = MentionScanner.scan(text)
        assertEquals(listOf("alice", "bob"), matches.map { it.name })
        assertEquals("@Alice", text.substring(matches[0].start, matches[0].end))
        assertEquals("@bob", text.substring(matches[1].start, matches[1].end))
    }

    @Test
    fun `parse dedupes while scan keeps every occurrence`() {
        assertEquals(2, MentionScanner.scan("@alice @alice").size)
        assertEquals(listOf("alice"), MentionScanner.parse("@alice @alice"))
    }

    @Test
    fun `email and short or digit-leading handles are not mentions`() {
        assertTrue(MentionScanner.parse("mail a@b.com").isEmpty())
        assertTrue(MentionScanner.parse("@ab").isEmpty())
        assertTrue(MentionScanner.parse("@1abc").isEmpty())
        assertTrue(MentionScanner.parse("no mentions").isEmpty())
        assertTrue(MentionScanner.parse("").isEmpty())
    }

    @Test
    fun `overlong handle is not partially matched`() {
        assertTrue(MentionScanner.parse("@" + "a".repeat(33)).isEmpty(), "33 位不能被截成 32 位")
        assertEquals(listOf("a".repeat(32)), MentionScanner.parse("@" + "a".repeat(32)))
    }

    @Test
    fun `parse caps distinct names to avoid notification storms`() {
        val many = (1..30).joinToString(" ") { "@user$it" }
        assertEquals(MentionScanner.MAX_MENTIONS, MentionScanner.parse(many).size)
    }

    @Test
    fun `scan does not cap so every mention can be highlighted`() {
        val many = (1..30).joinToString(" ") { "@user$it" }
        assertEquals(30, MentionScanner.scan(many).size, "高亮不该被通知上限截断")
    }

    @Test
    fun `parse caps distinct names not occurrences`() {
        // 重复 10 次 alice 再 @bob：配额按人算，bob 必须仍在列表里。
        val text = (1..10).joinToString(" ") { "@alice" } + " @bob"
        assertEquals(listOf("alice", "bob"), MentionScanner.parse(text))
    }

    @Test
    fun `parse still caps distinct names at MAX_MENTIONS`() {
        val many = (1..30).joinToString(" ") { "@user$it" }
        val parsed = MentionScanner.parse(many)
        assertEquals(MentionScanner.MAX_MENTIONS, parsed.size)
        assertEquals("user1", parsed.first())
        assertEquals("user${MentionScanner.MAX_MENTIONS}", parsed.last())
    }
}
