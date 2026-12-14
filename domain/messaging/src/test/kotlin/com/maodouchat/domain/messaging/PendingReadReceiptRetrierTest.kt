package com.maodouchat.domain.messaging

import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest

class PendingReadReceiptRetrierTest {

    private class FakeStore : PendingReadReceiptStore {
        val rows = mutableMapOf<Pair<String, String>, PendingReadReceipt>()
        var failNextClear: Boolean = false

        override suspend fun load(ownerUserId: String, chatId: String): PendingReadReceipt? =
            rows[ownerUserId to chatId]

        override suspend fun save(receipt: PendingReadReceipt) {
            rows[receipt.ownerUserId to receipt.chatId] = receipt
        }

        override suspend fun clear(ownerUserId: String, chatId: String, watermarkMessageId: String) {
            if (failNextClear) {
                failNextClear = false
                throw IOException("clear failed")
            }
            val key = ownerUserId to chatId
            if (rows[key]?.watermarkMessageId == watermarkMessageId) rows.remove(key)
        }

        fun get(ownerUserId: String, chatId: String): PendingReadReceipt? =
            rows[ownerUserId to chatId]
    }

    @Test
    fun firstEnqueueFailureKeepsWatermarkAndSecondRetrySucceeds() = runTest {
        val store = FakeStore()
        store.save(PendingReadReceipt("owner-1", "c1", "m1", 1000L, null))
        var enqueueFails = true
        val receipts = mutableListOf<Triple<String, String, Long?>>()
        val retrier = PendingReadReceiptRetrier(
            store = store,
            sessionMayContinue = { true },
            enqueueReadReceipt = { chatId, watermark, revision ->
                if (enqueueFails) throw IOException("offline")
                receipts += Triple(chatId, watermark, revision)
            },
            logWarning = { _, _ -> },
        )

        assertFalse(retrier.retry("owner-1", "c1"))
        assertEquals("m1", store.get("owner-1", "c1")?.watermarkMessageId)
        assertTrue(receipts.isEmpty())

        enqueueFails = false
        assertTrue(retrier.retry("owner-1", "c1"))
        assertEquals(listOf<Triple<String, String, Long?>>(Triple("c1", "m1", null)), receipts)
        assertNull(store.get("owner-1", "c1"))

        assertTrue(retrier.retry("owner-1", "c1"))
        assertEquals(1, receipts.size, "成功清除水印后不得再次入队")
    }

    @Test
    fun retryIsIsolatedByOwnerAndChat() = runTest {
        val store = FakeStore()
        store.save(PendingReadReceipt("owner-1", "c1", "own", 1000L, null))
        store.save(PendingReadReceipt("owner-2", "c1", "other-owner", 1000L, null))
        store.save(PendingReadReceipt("owner-1", "c2", "other-chat", 1000L, null))
        val receipts = mutableListOf<Triple<String, String, Long?>>()
        val retrier = PendingReadReceiptRetrier(
            store = store,
            sessionMayContinue = { true },
            enqueueReadReceipt = { chatId, watermark, revision ->
                receipts += Triple(chatId, watermark, revision)
            },
            logWarning = { _, _ -> },
        )

        assertTrue(retrier.retry("owner-1", "c1"))

        assertEquals(listOf<Triple<String, String, Long?>>(Triple("c1", "own", null)), receipts)
        assertNull(store.get("owner-1", "c1"))
        assertEquals("other-owner", store.get("owner-2", "c1")?.watermarkMessageId)
        assertEquals("other-chat", store.get("owner-1", "c2")?.watermarkMessageId)
    }

    @Test
    fun retryAfterClearFailureUsesSameDeterministicReceiptId() = runTest {
        val store = FakeStore()
        store.save(PendingReadReceipt("owner-1", "c1", "m1", 1000L, null))
        store.failNextClear = true
        var enqueueCalls = 0
        val receiptIds = mutableSetOf<String>()
        val retrier = PendingReadReceiptRetrier(
            store = store,
            sessionMayContinue = { true },
            enqueueReadReceipt = { _, watermark, _ ->
                enqueueCalls++
                receiptIds += receiptMessageId("READ_RECEIPT", watermark, "owner-1", 1)
            },
            logWarning = { _, _ -> },
        )

        assertFalse(retrier.retry("owner-1", "c1"))
        assertEquals(1, enqueueCalls)
        assertEquals(1, receiptIds.size)

        assertTrue(retrier.retry("owner-1", "c1"))
        assertEquals(2, enqueueCalls)
        assertEquals(1, receiptIds.size, "重试必须复用同一确定性回执 id")
        assertNull(store.get("owner-1", "c1"))
    }

    @Test
    fun cancellationDuringEnqueuePropagatesAndKeepsWatermark() = runTest {
        val store = FakeStore()
        store.save(PendingReadReceipt("owner-1", "c1", "m1", 1000L, null))
        val retrier = PendingReadReceiptRetrier(
            store = store,
            sessionMayContinue = { true },
            enqueueReadReceipt = { _, _, _ -> throw CancellationException("cancelled") },
            logWarning = { _, _ -> },
        )

        assertFailsWith<CancellationException> { retrier.retry("owner-1", "c1") }
        assertEquals("m1", store.get("owner-1", "c1")?.watermarkMessageId)
    }
}
