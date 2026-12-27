package com.maodouchat.domain.groups

import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.Test

class GroupPlayFieldEscapeTest {

    @Test
    fun `esc escapes pipe and caret`() {
        assertEquals("a\u0001b\u0002c", GroupPlayFieldEscape.esc("a|b^c"))
    }

    @Test
    fun `unesc restores pipe and caret`() {
        assertEquals("a|b^c", GroupPlayFieldEscape.unesc("a\u0001b\u0002c"))
    }

    @Test
    fun `esc unesc round-trip`() {
        val raw = "a|b^c|d"
        assertEquals(raw, GroupPlayFieldEscape.unesc(GroupPlayFieldEscape.esc(raw)))
    }

    @Test
    fun `plain text passes through unchanged`() {
        assertEquals("hello", GroupPlayFieldEscape.esc("hello"))
        assertEquals("hello", GroupPlayFieldEscape.unesc("hello"))
        assertEquals("", GroupPlayFieldEscape.esc(""))
    }

    @Test
    fun `format and parse tagged mode preserve escaping trimming and cap`() {
        val formatted = GroupPlayFieldEscape.formatTaggedMode("TAG:", "  a|b^c  ", "Alice", "demo")
        assertEquals("TAG:a\u0001b\u0002c|Alice demo", formatted)
        assertEquals("a|b^c", GroupPlayFieldEscape.parseTaggedMode("TAG:", formatted))

        val capped = GroupPlayFieldEscape.formatTaggedMode("TAG:", "x".repeat(50), "Alice", "demo")
        assertEquals("x".repeat(40), GroupPlayFieldEscape.parseTaggedMode("TAG:", capped))

        assertNull(GroupPlayFieldEscape.parseTaggedMode("OTHER:", formatted))
        assertNull(GroupPlayFieldEscape.parseTaggedMode("TAG:", GroupPlayFieldEscape.formatTaggedMode("TAG:", "   ", "Alice", "demo")))

        val untrimmed = GroupPlayFieldEscape.formatTaggedMode("TAG:", "  x|y  ", "Alice", "demo", maxLength = 6, trim = false)
        assertEquals("TAG:  x\u0001y |Alice demo", untrimmed)
        assertEquals("  x|y ", GroupPlayFieldEscape.parseTaggedMode("TAG:", untrimmed))
    }

    @Test
    fun `formatTaggedInt formats value with host suffix`() {
        assertEquals("NUM:42|Alice demo 42s", GroupPlayFieldEscape.formatTaggedInt("NUM:", 42, "Alice", "demo 42s"))
        assertEquals(42, GroupPlayFieldEscape.parseTaggedInt("NUM:", GroupPlayFieldEscape.formatTaggedInt("NUM:", 42, "Alice", "demo")))
    }

    @Test
    fun `parseTaggedRaw unescapes keeps blanks and rejects wrong prefix`() {
        assertEquals("a|b^c", GroupPlayFieldEscape.parseTaggedRaw("TAG:", "TAG:a\u0001b\u0002c|Alice demo"))
        assertEquals("", GroupPlayFieldEscape.parseTaggedRaw("TAG:", "TAG:|Alice demo"))
        assertNull(GroupPlayFieldEscape.parseTaggedRaw("OTHER:", "TAG:value|Alice demo"))
    }

    @Test
    fun `formatEscapedPair escapes both fields and appends host suffix`() {
        val formatted = GroupPlayFieldEscape.formatEscapedPair("PAIR:", "a|b", "c^d", "Alice", "pair game")
        assertEquals("PAIR:a\u0001b|c\u0002d|Alice pair game", formatted)
        assertEquals("a|b" to "c^d", GroupPlayFieldEscape.parseEscapedPair("PAIR:", formatted))
    }

    @Test
    fun `parseTaggedInt parses valid ints and rejects non-numeric or wrong prefix`() {
        assertEquals(42, GroupPlayFieldEscape.parseTaggedInt("NUM:", "NUM:42|Alice demo"))
        assertNull(GroupPlayFieldEscape.parseTaggedInt("NUM:", "NUM:abc|Alice demo"))
        assertNull(GroupPlayFieldEscape.parseTaggedInt("NUM:", "OTHER:42|Alice demo"))
    }

    @Test
    fun `formatEscapedList and parseEscapedList preserve escaping caps and drop blanks`() {
        val encoded = GroupPlayFieldEscape.formatEscapedList(listOf("a|1", "b^2", "123456"), maxItemLength = 4)
        assertEquals("a\u00011^b\u00022^1234", encoded)
        assertEquals(listOf("a|1", "b^2", "1234"), GroupPlayFieldEscape.parseEscapedList(encoded))
        assertEquals(listOf("x|y", "z^w"), GroupPlayFieldEscape.parseEscapedList("x\u0001y^ ^z\u0002w^"))
        assertEquals(emptyList(), GroupPlayFieldEscape.parseEscapedList("   ^  "))
    }
}
