package com.maodouchat.domain.messaging

import com.maodouchat.core.model.ChannelViewCountDto
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChannelViewTrackerTest {

    private fun message(
        id: String = "m1",
        type: MessageType = MessageType.TEXT,
        status: MessageStatus = MessageStatus.SENT,
    ) = Message(
        id = id,
        chatId = "ch1",
        senderId = "u1",
        content = "post",
        type = type,
        timestamp = 1L,
        status = status,
    )

    @Test
    fun shouldRecordOnlyEligibleMessagesInChannel() {
        val tracker = ChannelViewTracker { _, _ -> Result.success(ChannelViewCountDto(ok = true, count = 1L)) }

        assertFalse(tracker.shouldRecord(message(), isChannel = false))
        assertFalse(tracker.shouldRecord(message(id = ""), isChannel = true))
        assertFalse(tracker.shouldRecord(message(type = MessageType.SYSTEM), isChannel = true))
        assertFalse(tracker.shouldRecord(message(type = MessageType.SK_DIST), isChannel = true))
        assertFalse(tracker.shouldRecord(message(type = MessageType.REVOKED), isChannel = true))
        assertFalse(tracker.shouldRecord(message(status = MessageStatus.SENDING), isChannel = true))
        assertFalse(tracker.shouldRecord(message(status = MessageStatus.FAILED), isChannel = true))

        assertTrue(tracker.shouldRecord(message(type = MessageType.TEXT, status = MessageStatus.SENT), isChannel = true))
        assertTrue(tracker.shouldRecord(message(type = MessageType.IMAGE, status = MessageStatus.DELIVERED), isChannel = true))
    }

    @Test
    fun recordIfNeededDeduplicatesPerChatAndMessageAndIsolatesChats() = runTest {
        val calls = mutableListOf<Pair<String, String>>()
        val tracker = ChannelViewTracker { chatId, messageId ->
            calls += chatId to messageId
            Result.success(ChannelViewCountDto(ok = true, count = calls.size.toLong()))
        }

        assertEquals(1L, tracker.recordIfNeeded("ch1", "m1"))
        assertNull(tracker.recordIfNeeded("ch1", "m1"))
        assertTrue(tracker.hasAttempted("ch1", "m1"))

        assertEquals(2L, tracker.recordIfNeeded("ch2", "m1"))
        assertEquals(3L, tracker.recordIfNeeded("ch1", "m2"))
        assertEquals(listOf("ch1" to "m1", "ch2" to "m1", "ch1" to "m2"), calls)

        tracker.clear()
        assertFalse(tracker.hasAttempted("ch1", "m1"))
        assertEquals(4L, tracker.recordIfNeeded("ch1", "m1"))
    }

    @Test
    fun recordIfNeededSilentlyIgnoresFailureWithoutRetrying() = runTest {
        var calls = 0
        val tracker = ChannelViewTracker { _, _ ->
            calls++
            Result.failure(RuntimeException("network down"))
        }

        assertNull(tracker.recordIfNeeded("ch1", "m1"))
        assertNull(tracker.recordIfNeeded("ch1", "m1"))
        assertEquals(1, calls)
    }

    @Test
    fun recordIfNeededSwallowsUnexpectedException() = runTest {
        val tracker = ChannelViewTracker { _, _ ->
            throw IllegalStateException("boom")
        }

        assertNull(tracker.recordIfNeeded("ch1", "m1"))
        assertTrue(tracker.hasAttempted("ch1", "m1"))
    }

    @Test
    fun recordIfNeededRethrowsCancellationAndAllowsRetry() = runTest {
        var attempt = 0
        val tracker = ChannelViewTracker { _, _ ->
            attempt++
            if (attempt == 1) throw CancellationException("cancelled")
            Result.success(ChannelViewCountDto(ok = true, count = 9L))
        }

        assertFailsWith<CancellationException> {
            tracker.recordIfNeeded("ch1", "m1")
        }
        assertFalse(tracker.hasAttempted("ch1", "m1"))
        assertEquals(9L, tracker.recordIfNeeded("ch1", "m1"))
    }

    @Test
    fun attemptedKeysAreBoundedByFifoEviction() = runTest {
        val tracker = ChannelViewTracker(maxEntries = 2) { _, _ ->
            Result.success(ChannelViewCountDto(ok = true, count = 1L))
        }
        tracker.recordIfNeeded("ch1", "m1")
        tracker.recordIfNeeded("ch1", "m2")
        tracker.recordIfNeeded("ch1", "m3")

        assertFalse(tracker.hasAttempted("ch1", "m1"), "最老的去重键应被淘汰以封顶内存")
        assertTrue(tracker.hasAttempted("ch1", "m2"))
        assertTrue(tracker.hasAttempted("ch1", "m3"))
    }
}
