package com.maodouchat.domain.messaging

import com.maodouchat.core.model.InlineKeyboardButton
import com.maodouchat.core.model.MessageMeta
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ForwardMetaPolicyTest {
    @Test
    fun `scrub removes source-chat references and local-only state`() {
        val source = MessageMeta(
            mentions = listOf("user-a"),
            replyToId = "source-message",
            forwardedFrom = null,
            voiceTranscript = "private transcript",
            translations = mapOf("en" to "hello"),
            preferredTranslationLanguage = "en",
            aiImageAnalyses = mapOf("describe" to "cat"),
            preferredImageAnalysisMode = "describe",
            aiFileAnalyses = mapOf("summary" to "doc"),
            preferredFileAnalysisMode = "summary",
            aiFileLastQuestion = "what?",
            aiAssisted = true,
            aiAssistantMode = "chat",
            viewOnceOpened = true,
            spoilerRevealed = true,
            inlineKeyboard = listOf(listOf(InlineKeyboardButton("open", "callback"))),
            forceReply = true,
            viewOnce = true,
            spoilerMedia = true,
            voiceDurationMs = 4_200L,
            topicId = "topic_src",
        )

        val scrubbed = ForwardMetaPolicy.scrub(source, "Alice")

        assertEquals("Alice", scrubbed.forwardedFrom)
        assertEquals(emptyList<String>(), scrubbed.mentions)
        assertNull(scrubbed.replyToId)
        assertNull(scrubbed.voiceTranscript)
        assertTrue(scrubbed.translations.isEmpty())
        assertNull(scrubbed.preferredTranslationLanguage)
        assertTrue(scrubbed.aiImageAnalyses.isEmpty())
        assertNull(scrubbed.preferredImageAnalysisMode)
        assertTrue(scrubbed.aiFileAnalyses.isEmpty())
        assertNull(scrubbed.preferredFileAnalysisMode)
        assertNull(scrubbed.aiFileLastQuestion)
        assertFalse(scrubbed.aiAssisted)
        assertNull(scrubbed.aiAssistantMode)
        assertFalse(scrubbed.viewOnceOpened)
        assertFalse(scrubbed.spoilerRevealed)
        assertTrue(scrubbed.inlineKeyboard.isEmpty())
        assertFalse(scrubbed.forceReply)
        assertTrue(scrubbed.viewOnce)
        assertTrue(scrubbed.spoilerMedia)
        assertEquals(4_200L, scrubbed.voiceDurationMs)
        assertNull(scrubbed.topicId)
    }

    @Test
    fun `scrub preserves the original forwarded source across re-forward`() {
        val scrubbed = ForwardMetaPolicy.scrub(
            MessageMeta(forwardedFrom = "Original"),
            sourceName = "Alice",
        )

        assertEquals("Original", scrubbed.forwardedFrom)
    }
}
