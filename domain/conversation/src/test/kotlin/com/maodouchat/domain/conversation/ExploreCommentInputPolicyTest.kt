package com.maodouchat.domain.conversation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ExploreCommentInputPolicyTest {

    @Test
    fun `800 characters are accepted and trimmed`() {
        val submission = ExploreCommentInputPolicy.evaluate("  ${"a".repeat(800)}  ")
        assertEquals(800, submission.text.length)
        assertNull(submission.rejection)
    }

    @Test
    fun `801 characters are rejected before the server sees them`() {
        val submission = ExploreCommentInputPolicy.evaluate("a".repeat(801))
        assertEquals(ExploreCommentInputPolicy.Rejection.TOO_LONG, submission.rejection)
    }

    @Test
    fun `blank comment is rejected`() {
        val submission = ExploreCommentInputPolicy.evaluate("   ")
        assertEquals(ExploreCommentInputPolicy.Rejection.BLANK, submission.rejection)
    }

    @Test
    fun `limit truncates pasted text to 800 characters`() {
        assertEquals(800, ExploreCommentInputPolicy.limit("a".repeat(1_200)).length)
        assertEquals("short", ExploreCommentInputPolicy.limit("short"))
    }
}
