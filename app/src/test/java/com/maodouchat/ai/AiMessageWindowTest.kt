package com.maodouchat.ai

import com.maodouchat.core.model.Message
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * DAO 的 getSearchableMessagesForChat 是 ORDER BY timestamp DESC（最新在前）。
 * AI 管线要的是「最新 N 条，按时间正序」；takeLast 会拿到窗口里最旧的 N 条且顺序反了。
 */
class AiMessageWindowTest {

    private fun message(id: String, timestamp: Long) = Message(
        id = id,
        chatId = "c1",
        senderId = "u1",
        content = id,
        timestamp = timestamp,
    )

    private val newestFirst = listOf(
        message("m5", 5),
        message("m4", 4),
        message("m3", 3),
        message("m2", 2),
        message("m1", 1),
    )

    @Test
    fun `latest window keeps the newest rows and restores chronological order`() {
        assertEquals(
            listOf("m3", "m4", "m5"),
            AiMessageWindow.latestChronological(newestFirst, 3).map { it.id },
        )
    }

    @Test
    fun `limit larger than input keeps everything in chronological order`() {
        assertEquals(
            listOf("m1", "m2", "m3", "m4", "m5"),
            AiMessageWindow.latestChronological(newestFirst, 99).map { it.id },
        )
    }

    @Test
    fun `non positive limit yields an empty window`() {
        assertEquals(emptyList<Message>(), AiMessageWindow.latestChronological(newestFirst, 0))
        assertEquals(emptyList<Message>(), AiMessageWindow.latestChronological(newestFirst, -1))
    }

    @Test
    fun `chronological reverses a full descending result`() {
        assertEquals(
            listOf("m1", "m2", "m3", "m4", "m5"),
            AiMessageWindow.chronological(newestFirst).map { it.id },
        )
    }

    @Test
    fun `empty input stays empty`() {
        assertEquals(emptyList<Message>(), AiMessageWindow.latestChronological(emptyList(), 5))
        assertEquals(emptyList<Message>(), AiMessageWindow.chronological(emptyList()))
    }
}
