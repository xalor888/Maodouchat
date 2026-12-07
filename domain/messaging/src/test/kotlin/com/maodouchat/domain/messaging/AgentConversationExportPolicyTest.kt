package com.maodouchat.domain.messaging

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AgentConversationExportPolicyTest {

    private fun user(text: String) = AgentChatMessage(role = "user", content = text)
    private fun assistant(text: String) = AgentChatMessage(role = "assistant", content = text)
    private fun tool(text: String) = AgentChatMessage(role = "tool", content = text, toolName = "search")

    @Test
    fun `exports user and assistant turns with labels in order`() {
        val markdown = AgentConversationExportPolicy.toMarkdown(
            listOf(user("q1"), assistant("a1")),
            userLabel = "我",
            assistantLabel = "助手"
        )
        assertEquals("**我**\n\nq1\n\n---\n\n**助手**\n\na1", markdown)
    }

    @Test
    fun `skips tool rows and blank content`() {
        val markdown = AgentConversationExportPolicy.toMarkdown(
            listOf(user("  "), tool("result"), assistant("a1")),
            userLabel = "User",
            assistantLabel = "Assistant"
        )
        assertEquals("**Assistant**\n\na1", markdown)
    }

    @Test
    fun `empty conversation exports empty string`() {
        assertEquals("", AgentConversationExportPolicy.toMarkdown(emptyList(), "U", "A"))
        assertEquals("", AgentConversationExportPolicy.toMarkdown(listOf(tool("x")), "U", "A"))
    }

    @Test
    fun `long conversations are truncated with a marker`() {
        val markdown = AgentConversationExportPolicy.toMarkdown(
            listOf(user("x".repeat(AgentConversationExportPolicy.MAX_EXPORT_CHARS + 1_000))),
            userLabel = "U",
            assistantLabel = "A"
        )
        assertTrue(markdown.length <= AgentConversationExportPolicy.MAX_EXPORT_CHARS + 10)
        assertTrue(markdown.endsWith("…"))
    }
}
