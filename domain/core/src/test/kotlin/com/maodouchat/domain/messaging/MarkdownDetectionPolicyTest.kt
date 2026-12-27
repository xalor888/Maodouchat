package com.maodouchat.domain.messaging

import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.Test

class MarkdownDetectionPolicyTest {

    @Test
    fun `looks like markdown basics`() {
        assertTrue(MarkdownDetectionPolicy.looksLikeMarkdown("# title"))
        assertTrue(MarkdownDetectionPolicy.looksLikeMarkdown("**bold**"))
        assertTrue(MarkdownDetectionPolicy.looksLikeMarkdown("- item"))
        assertFalse(MarkdownDetectionPolicy.looksLikeMarkdown("plain text"))
        assertFalse(MarkdownDetectionPolicy.looksLikeMarkdown(""))
    }

    @Test
    fun `recognizes inline marker tokens and footnotes`() {
        assertTrue(MarkdownDetectionPolicy.looksLikeMarkdown("hello ~wm:tag"))
        assertTrue(MarkdownDetectionPolicy.looksLikeMarkdown("prefix ~tr:text"))
        assertTrue(MarkdownDetectionPolicy.looksLikeMarkdown("~~cite:ref"))
        assertTrue(MarkdownDetectionPolicy.looksLikeMarkdown("note [^1]"))
        assertTrue(MarkdownDetectionPolicy.looksLikeMarkdown("[^1]: detail"))
        assertFalse(MarkdownDetectionPolicy.looksLikeMarkdown("plain ~unknown:value"))
    }
}
