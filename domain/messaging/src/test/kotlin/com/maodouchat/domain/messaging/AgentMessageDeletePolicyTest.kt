package com.maodouchat.domain.messaging

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AgentMessageDeletePolicyTest {

    private fun msg(role: String, content: String = role) = AgentChatMessage(role = role, content = content)

    @Test
    fun `deleting a user row removes only that row`() {
        val rows = listOf(msg("user"), msg("assistant"), msg("tool"), msg("user"))
        assertEquals(listOf(0), AgentMessageDeletePolicy.removalIndices(rows, 0))
        assertEquals(listOf(3), AgentMessageDeletePolicy.removalIndices(rows, 3))
    }

    @Test
    fun `deleting an assistant row also drops the tool receipts of the same turn`() {
        val rows = listOf(
            msg("user"),
            msg("assistant"),
            msg("tool"),
            msg("tool"),
            msg("assistant"),
            msg("user")
        )
        assertEquals(listOf(1, 2, 3), AgentMessageDeletePolicy.removalIndices(rows, 1))
    }

    @Test
    fun `deleting a tool receipt drops its whole contiguous tool block`() {
        val rows = listOf(
            msg("user"),
            msg("assistant"),
            msg("tool"),
            msg("tool"),
            msg("assistant")
        )
        assertEquals(listOf(2, 3), AgentMessageDeletePolicy.removalIndices(rows, 3))
    }

    @Test
    fun `system rows are untouched neighbours`() {
        val rows = listOf(msg("assistant"), msg("system"), msg("tool"))
        assertEquals(listOf(0), AgentMessageDeletePolicy.removalIndices(rows, 0))
    }

    @Test
    fun `out of range index removes nothing`() {
        val rows = listOf(msg("user"))
        assertTrue(AgentMessageDeletePolicy.removalIndices(rows, -1).isEmpty())
        assertTrue(AgentMessageDeletePolicy.removalIndices(rows, 9).isEmpty())
        assertTrue(AgentMessageDeletePolicy.removalIndices(emptyList(), 0).isEmpty())
    }
}
