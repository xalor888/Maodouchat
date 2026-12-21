package com.maodouchat.domain.messaging

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AgentQuoteContextPolicyTest {

    private fun message(content: String) = AgentChatMessage(role = "assistant", content = content)

    @Test
    fun `compose without quote only trims the text`() {
        assertEquals("hello", AgentQuoteContextPolicy.compose("  hello  ", null))
    }

    @Test
    fun `compose prefixes the quoted content as markdown quote lines`() {
        val quoted = message("line one\nline two")
        assertEquals("> line one\n> line two\n\nwhy?", AgentQuoteContextPolicy.compose("why?", quoted))
    }

    @Test
    fun `quote block truncates long content and keeps a marker`() {
        val quoted = message("x".repeat(AgentQuoteContextPolicy.MAX_QUOTE_CHARS + 50))
        val block = AgentQuoteContextPolicy.quoteBlock(quoted)
        assertEquals("> " + "x".repeat(AgentQuoteContextPolicy.MAX_QUOTE_CHARS) + "…", block)
    }

    @Test
    fun `quote block caps the number of quoted lines`() {
        val quoted = message((1..10).joinToString("\n") { "line$it" })
        val block = AgentQuoteContextPolicy.quoteBlock(quoted)
        assertEquals(AgentQuoteContextPolicy.MAX_QUOTE_LINES, block.lines().size)
        assertEquals("> line1", block.lines().first())
    }

    @Test
    fun `blank quote content falls back to the plain question`() {
        assertEquals("why?", AgentQuoteContextPolicy.compose("why?", message("   ")))
    }
}
