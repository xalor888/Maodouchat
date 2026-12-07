package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentToolCardPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AgentToolCardPolicyTest {

    private fun tool(content: String, name: String? = "list_chats") =
        AgentChatMessage(role = "tool", content = content, toolName = name)

    @Test
    fun `success result is classified as success`() {
        assertEquals(AgentToolCardPolicy.Status.SUCCESS, AgentToolCardPolicy.statusOf(tool("c1\tAlice")))
    }

    @Test
    fun `error prefixed result is classified as failure`() {
        assertEquals(AgentToolCardPolicy.Status.FAILURE, AgentToolCardPolicy.statusOf(tool("Error: not signed in")))
    }

    @Test
    fun `missing tool result placeholder is a failure`() {
        assertEquals(
            AgentToolCardPolicy.Status.FAILURE,
            AgentToolCardPolicy.statusOf(tool(AgentToolHistoryRepair.MISSING_TOOL_RESULT))
        )
    }

    @Test
    fun `user rejection is its own status`() {
        assertEquals(
            AgentToolCardPolicy.Status.REJECTED,
            AgentToolCardPolicy.statusOf(tool("用户拒绝了 send_text_message"))
        )
    }

    @Test
    fun `english rejection text is also rejected`() {
        assertEquals(
            AgentToolCardPolicy.Status.REJECTED,
            AgentToolCardPolicy.statusOf(tool("User rejected send_text_message"))
        )
    }

    @Test
    fun `retry is offered only for failures`() {
        assertTrue(AgentToolCardPolicy.showRetry(tool("Error: boom")))
        assertFalse(AgentToolCardPolicy.showRetry(tool("ok")))
        assertFalse(AgentToolCardPolicy.showRetry(tool("用户拒绝了 x")))
    }

    @Test
    fun `result preview is clamped and single line`() {
        val long = tool("a".repeat(400))
        val preview = AgentToolCardPolicy.resultPreview(long)
        assertTrue(preview.length <= AgentToolCardPolicy.PREVIEW_CHARS)
        assertTrue(preview.endsWith("…"))
        val multi = AgentToolCardPolicy.resultPreview(tool("line1\nline2\ttab"))
        assertFalse(multi.contains("\n"))
        assertFalse(multi.contains("\t"))
    }

    @Test
    fun `blank result reports the empty placeholder`() {
        assertEquals(
            AgentToolCardPolicy.EMPTY_RESULT,
            AgentToolCardPolicy.resultPreview(tool("   "))
        )
    }

    @Test
    fun `tool label falls back for blank names`() {
        assertEquals("", AgentToolCardPolicy.toolLabel(tool("ok", name = "  ")))
        assertEquals("list_chats", AgentToolCardPolicy.toolLabel(tool("ok")))
    }

    @Test
    fun `arguments summary is clamped`() {
        val summary = AgentToolCardPolicy.argumentsSummary("""{"chatId":"${"x".repeat(300)}"}""")
        assertTrue(summary.length <= AgentToolCardPolicy.ARGS_CHARS)
        assertEquals("", AgentToolCardPolicy.argumentsSummary("   "))
    }
}
