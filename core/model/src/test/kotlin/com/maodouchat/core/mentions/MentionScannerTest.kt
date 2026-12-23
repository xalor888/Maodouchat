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
    fun `caps results to avoid storms`() {
        val many = (1..30).joinToString(" ") { "@user$it" }
        assertEquals(MentionScanner.MAX_MENTIONS, MentionScanner.scan(many).size)
    }
}
