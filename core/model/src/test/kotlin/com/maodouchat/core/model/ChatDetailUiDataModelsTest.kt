package com.maodouchat.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatDetailUiDataModelsTest {

    @Test
    fun `read count holds read and total`() {
        assertEquals(ReadCountUi(3, 5), ReadCountUi(read = 3, total = 5))
    }

    @Test
    fun `read receipt defaults to unknown presence`() {
        val receipt = ReadReceiptUi(userId = "u1", name = "Ann")
        assertEquals(null, receipt.avatar)
        assertEquals(null, receipt.readAt)
        assertEquals(null, receipt.playedAt)
        assertEquals(false, receipt.isOnline)
    }

    @Test
    fun `summary history carries its scope`() {
        val item = AiSummaryHistoryUi(
            cacheKey = "k",
            summary = "s",
            scope = AiSummaryScope.TODAY,
            messageCount = 12,
            createdAt = 1000L
        )
        assertEquals(AiSummaryScope.TODAY, item.scope)
        assertEquals(12, item.messageCount)
    }

    @Test
    fun `ai operation defaults to no retry timing`() {
        val op = AiOperationUi(id = "o1", type = "t", state = "s", attempts = 1, lastErrorCode = null)
        assertEquals(null, op.nextRetryAtMs)
        assertEquals(null, op.retryAfterSeconds)
    }

    @Test
    fun `beginSend and endSend track concurrent pending sends and preparing attachments`() {
        val started = ChatDetailUiState().beginSend().beginSend()
        assertEquals(2, started.pendingSendCount)
        assertTrue(started.isSending)

        val oneLeft = started.endSend()
        assertEquals(1, oneLeft.pendingSendCount)
        assertTrue(oneLeft.isSending)

        val allDone = oneLeft.endSend()
        assertEquals(0, allDone.pendingSendCount)
        assertFalse(allDone.isSending)

        val withPreparing = ChatDetailUiState(preparingAttachmentMessageIds = setOf("m1")).beginSend()
        val afterSend = withPreparing.endSend()
        assertEquals(0, afterSend.pendingSendCount)
        assertTrue(afterSend.isSending)

        val afterPreparingCleared = afterSend.copy(preparingAttachmentMessageIds = emptySet()).endSend()
        assertEquals(0, afterPreparingCleared.pendingSendCount)
        assertFalse(afterPreparingCleared.isSending)
    }

    @Test
    fun `endSend never drops below zero`() {
        val state = ChatDetailUiState().endSend()
        assertEquals(0, state.pendingSendCount)
        assertFalse(state.isSending)
    }

    @Test
    fun `channelViewCounts defaults to empty map and updates cleanly`() {
        val initial = ChatDetailUiState()
        assertTrue(initial.channelViewCounts.isEmpty())

        val updated = initial.copy(channelViewCounts = mapOf("msg-1" to 42L, "msg-2" to 7L))
        assertEquals(mapOf("msg-1" to 42L, "msg-2" to 7L), updated.channelViewCounts)
    }

    @Test
    fun `pluginBadges defaults to empty map and updates cleanly`() {
        val initial = ChatDetailUiState()
        assertTrue(initial.pluginBadges.isEmpty())

        val badge = MessagePluginBadge(id = "ui.demo:release", text = "Release", color = 0xFF34C759.toInt())
        val updated = initial.copy(pluginBadges = mapOf("msg-1" to listOf(badge)))
        assertEquals(mapOf("msg-1" to listOf(badge)), updated.pluginBadges)
    }
}
