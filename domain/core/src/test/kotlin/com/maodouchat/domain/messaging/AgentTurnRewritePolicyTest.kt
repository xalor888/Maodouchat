package com.maodouchat.domain.messaging

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class AgentTurnRewritePolicyTest {

    private fun user(text: String) = AgentChatMessage(role = "user", content = text)
    private fun assistant(text: String) = AgentChatMessage(role = "assistant", content = text)
    private fun tool(text: String) = AgentChatMessage(role = "tool", content = text, toolName = "search")

    @Test
    fun `regenerate drops from the user turn that produced the reply`() {
        val messages = listOf(user("q1"), assistant("a1"), user("q2"), tool("r"), assistant("a2"))
        val plan = AgentTurnRewritePolicy.regeneratePlan(messages, 4)
        assertEquals(AgentRewritePlan(dropFromIndex = 2, userText = "q2"), plan)
    }

    @Test
    fun `regenerate rejects non assistant targets and replies without a user turn`() {
        val messages = listOf(user("q1"), assistant("a1"))
        assertNull(AgentTurnRewritePolicy.regeneratePlan(messages, 0))
        assertNull(AgentTurnRewritePolicy.regeneratePlan(messages, 99))
        assertNull(AgentTurnRewritePolicy.regeneratePlan(listOf(assistant("only")), 0))
    }

    @Test
    fun `regenerate rejects a user turn with blank content`() {
        assertNull(AgentTurnRewritePolicy.regeneratePlan(listOf(user("  "), assistant("a")), 1))
    }

    @Test
    fun `edit plan drops from the edited user message`() {
        val messages = listOf(user("q1"), assistant("a1"), user("q2"), assistant("a2"))
        val plan = AgentTurnRewritePolicy.editPlan(messages, 0, "  q1 fixed  ")
        assertEquals(AgentRewritePlan(dropFromIndex = 0, userText = "q1 fixed"), plan)
    }

    @Test
    fun `edit plan rejects non user targets blank text and bad indices`() {
        val messages = listOf(user("q1"), assistant("a1"))
        assertNull(AgentTurnRewritePolicy.editPlan(messages, 1, "x"))
        assertNull(AgentTurnRewritePolicy.editPlan(messages, 0, "   "))
        assertNull(AgentTurnRewritePolicy.editPlan(messages, -1, "x"))
        assertNull(AgentTurnRewritePolicy.editPlan(messages, 9, "x"))
    }
}
