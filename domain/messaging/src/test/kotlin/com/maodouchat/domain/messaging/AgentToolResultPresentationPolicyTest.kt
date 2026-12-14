package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AgentToolResultPresentationPolicyTest {

    @Test
    fun `host error receipts are recognized`() {
        assertTrue(AgentToolResultPresentationPolicy.isError("Error: contact not found"))
        assertTrue(AgentToolResultPresentationPolicy.isError("  Error: not signed in"))
        assertTrue(AgentToolResultPresentationPolicy.isError("error: boom"))
    }

    @Test
    fun `normal tool results are not hidden`() {
        assertFalse(AgentToolResultPresentationPolicy.isError("c1\tAlice\thi"))
        assertFalse(AgentToolResultPresentationPolicy.isError("没有找到匹配消息"))
    }

    @Test
    fun `preview is trimmed and capped`() {
        assertEquals("c1\tAlice\thi", AgentToolResultPresentationPolicy.preview("  c1\tAlice\thi\n"))
        assertEquals(80, AgentToolResultPresentationPolicy.preview("x".repeat(200)).length)
    }
}
