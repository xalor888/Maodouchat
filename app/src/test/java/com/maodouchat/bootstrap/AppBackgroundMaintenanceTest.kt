package com.maodouchat.bootstrap

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AppBackgroundMaintenanceTest {

    private class RecordingSignalKeyOps(
        private val events: MutableList<String>,
        private val onInitialize: suspend () -> Unit = {},
        private val onReplenish: suspend () -> Unit = {},
        private val onRotate: suspend () -> Unit = {},
    ) : SignalKeyMaintenanceOps {
        override suspend fun initialize(token: String?, userId: String) {
            events += "initialize:$userId"
            onInitialize()
        }

        override suspend fun replenishPreKeysIfNeeded(token: String?, userId: String) {
            events += "replenish:$userId"
            onReplenish()
        }

        override suspend fun rotateSignedPreKeyIfNeeded(token: String?, userId: String) {
            events += "rotate:$userId"
            onRotate()
        }
    }

    @Test
    fun `cold start runs steps in order and keeps user-visible sync ahead of ocr`() = runTest {
        val events = mutableListOf<String>()
        ColdStartInitializer(
            warmDatabase = { events += "warm-db" },
            warmSignalProtocol = { events += "warm-signal" },
            startMessagingRuntime = { events += "start-runtime" },
            readSession = { ColdStartSessionSnapshot("user-1", "tok-1", isLoggedIn = true) },
            mayContinue = { owner -> owner == "user-1" },
            signalKeyOps = RecordingSignalKeyOps(events),
            startSenderKeyRetry = { events += "start-sender-key" },
            ensureAiTaskReminders = { events += "ai-reminders" },
            reconcileAttachmentTransfers = { events += "reconcile-attachments" },
            syncMessagingV2 = { events += "sync-v2" },
            pullAndApplyClientPrefs = { events += "pull-prefs" },
            runImageOcrOnce = { events += "ocr" },
        ).run()

        assertEquals(
            listOf(
                "warm-db",
                "warm-signal",
                "start-runtime",
                "initialize:user-1",
                "replenish:user-1",
                "rotate:user-1",
                "start-sender-key",
                "ai-reminders",
                "reconcile-attachments",
                "sync-v2",
                "pull-prefs",
                "ocr",
            ),
            events,
        )
    }

    @Test
    fun `cold start aborts remaining steps when session changes during crypto restore`() = runTest {
        val events = mutableListOf<String>()
        var sessionValid = true
        ColdStartInitializer(
            warmDatabase = { events += "warm-db" },
            warmSignalProtocol = { events += "warm-signal" },
            startMessagingRuntime = { events += "start-runtime" },
            readSession = { ColdStartSessionSnapshot("user-1", "tok-1", isLoggedIn = true) },
            mayContinue = { sessionValid },
            signalKeyOps = RecordingSignalKeyOps(
                events = events,
                onInitialize = { sessionValid = false },
            ),
            startSenderKeyRetry = { events += "start-sender-key" },
            ensureAiTaskReminders = { events += "ai-reminders" },
            reconcileAttachmentTransfers = { events += "reconcile-attachments" },
            syncMessagingV2 = { events += "sync-v2" },
            pullAndApplyClientPrefs = { events += "pull-prefs" },
            runImageOcrOnce = { events += "ocr" },
        ).run()

        assertEquals(
            listOf("warm-db", "warm-signal", "start-runtime", "initialize:user-1"),
            events,
        )
    }

    @Test
    fun `cold start skips sync prefs and ocr when session becomes stale after crypto restore`() = runTest {
        val events = mutableListOf<String>()
        var sessionValid = true
        ColdStartInitializer(
            warmDatabase = { events += "warm-db" },
            warmSignalProtocol = { events += "warm-signal" },
            startMessagingRuntime = { events += "start-runtime" },
            readSession = { ColdStartSessionSnapshot("user-1", "tok-1", isLoggedIn = true) },
            mayContinue = { sessionValid },
            signalKeyOps = RecordingSignalKeyOps(events),
            startSenderKeyRetry = {
                events += "start-sender-key"
                sessionValid = false
            },
            ensureAiTaskReminders = { events += "ai-reminders" },
            reconcileAttachmentTransfers = { events += "reconcile-attachments" },
            syncMessagingV2 = { events += "sync-v2" },
            pullAndApplyClientPrefs = { events += "pull-prefs" },
            runImageOcrOnce = { events += "ocr" },
        ).run()

        assertFalse(events.contains("sync-v2"))
        assertFalse(events.contains("pull-prefs"))
        assertFalse(events.contains("ocr"))
    }

    @Test
    fun `cold start skips prekey work when initialize fails but continues non-crypto startup`() = runTest {
        val events = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        ColdStartInitializer(
            warmDatabase = { events += "warm-db" },
            warmSignalProtocol = { events += "warm-signal" },
            startMessagingRuntime = { events += "start-runtime" },
            readSession = { ColdStartSessionSnapshot("user-1", "tok-1", isLoggedIn = true) },
            mayContinue = { true },
            signalKeyOps = RecordingSignalKeyOps(
                events = events,
                onInitialize = { throw IllegalStateException("offline") },
            ),
            startSenderKeyRetry = { events += "start-sender-key" },
            ensureAiTaskReminders = { events += "ai-reminders" },
            reconcileAttachmentTransfers = { events += "reconcile-attachments" },
            syncMessagingV2 = { events += "sync-v2" },
            pullAndApplyClientPrefs = { events += "pull-prefs" },
            runImageOcrOnce = { events += "ocr" },
            logWarning = { message, _ -> warnings += message },
        ).run()

        assertFalse(events.contains("replenish:user-1"))
        assertFalse(events.contains("rotate:user-1"))
        assertTrue(events.contains("start-sender-key"))
        assertTrue(events.contains("sync-v2"))
        assertEquals(listOf("Signal restore on cold start failed"), warnings)
    }

    @Test
    fun `periodic signal maintenance skips initialize continues after replenish error and rethrows cancel`() = runTest {
        val events = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        val completed = maintainSignalKeys(
            token = "tok-1",
            expectedUserId = "user-1",
            includeInitialize = false,
            stillCurrent = { true },
            ops = RecordingSignalKeyOps(
                events = events,
                onReplenish = { throw IllegalStateException("transient") },
            ),
            logWarning = { message, _ -> warnings += message },
        )
        assertTrue(completed)
        assertEquals(listOf("replenish:user-1", "rotate:user-1"), events)
        assertEquals(listOf("PreKey replenish failed"), warnings)

        assertFailsWith<CancellationException> {
            maintainSignalKeys(
                token = "tok-1",
                expectedUserId = "user-1",
                includeInitialize = false,
                stillCurrent = { true },
                ops = RecordingSignalKeyOps(
                    events = mutableListOf(),
                    onReplenish = { throw CancellationException("cancelled") },
                ),
                logWarning = { _, _ -> },
            )
        }
    }

    @Test
    fun `expired message cleaner batches lookup and deletion by chunk size`() = runTest {
        val expiredIds = (1..1005).map { index -> "msg-$index" }
        val lookupChunks = mutableListOf<Int>()
        val deleteChunks = mutableListOf<Int>()
        val mediaDeleted = mutableListOf<String>()
        var notificationItemsDeleted: List<String> = emptyList()
        val cancelledChats = mutableListOf<String>()

        val deleted = ExpiredMessageCleaner(
            currentLoggedInUserId = { "user-1" },
            mayContinue = { it == "user-1" },
            nowMs = { 10_000L },
            getExpiredMessageIds = { expiredIds },
            getChatIdsForMessages = { chunk ->
                lookupChunks += chunk.size
                chunk.map { id -> if (id.endsWith("0")) "chat-a" else "chat-b" }
            },
            deleteMessagesByIds = { chunk -> deleteChunks += chunk.size },
            deleteCachedMedia = { id -> mediaDeleted += id },
            deleteNotificationItems = { ids -> notificationItemsDeleted = ids },
            cancelMessageNotification = { chatId -> cancelledChats += chatId },
        ).cleanOnce()

        assertEquals(1005, deleted)
        assertEquals(listOf(900, 105), lookupChunks)
        assertEquals(listOf(900, 105), deleteChunks)
        assertEquals(1005, mediaDeleted.size)
        assertEquals(1005, notificationItemsDeleted.size)
        assertEquals(listOf("chat-b", "chat-a"), cancelledChats)
    }

    @Test
    fun `expired message cleaner aborts deletion when session switches mid scan`() = runTest {
        var sessionValid = true
        var deleteCalled = false
        var mediaCalled = false
        var trayCancelled = false

        val deleted = ExpiredMessageCleaner(
            currentLoggedInUserId = { "user-1" },
            mayContinue = { sessionValid },
            nowMs = { 10_000L },
            getExpiredMessageIds = { listOf("msg-1") },
            getChatIdsForMessages = {
                sessionValid = false
                listOf("chat-1")
            },
            deleteMessagesByIds = { deleteCalled = true },
            deleteCachedMedia = { mediaCalled = true },
            deleteNotificationItems = { trayCancelled = true },
            cancelMessageNotification = { trayCancelled = true },
        ).cleanOnce()

        assertEquals(0, deleted)
        assertFalse(deleteCalled)
        assertFalse(mediaCalled)
        assertFalse(trayCancelled)
    }

    @Test
    fun `expired message cleaner isolates notification and tray cleanup failures`() = runTest {
        val cancelledChats = mutableListOf<String>()
        val deleted = ExpiredMessageCleaner(
            currentLoggedInUserId = { "user-1" },
            mayContinue = { true },
            nowMs = { 10_000L },
            getExpiredMessageIds = { listOf("msg-1") },
            getChatIdsForMessages = { listOf("chat-1") },
            deleteMessagesByIds = {},
            deleteCachedMedia = {},
            deleteNotificationItems = { throw IllegalStateException("center failed") },
            cancelMessageNotification = { chatId ->
                cancelledChats += chatId
                throw IllegalStateException("tray failed")
            },
        ).cleanOnce()

        assertEquals(1, deleted)
        assertEquals(listOf("chat-1"), cancelledChats)
    }

    @Test
    fun `periodic maintenance recovers from non-cancel errors and stops when cancelled`() = runTest {
        var runs = 0
        val warnings = mutableListOf<String>()
        val job = launchPeriodicMaintenance(
            scope = backgroundScope,
            intervalMs = 1_000L,
            failureMessage = "tick failed",
            logWarning = { message, _ -> warnings += message },
        ) {
            runs += 1
            if (runs == 1) throw IllegalStateException("transient")
        }

        advanceTimeBy(1_000L)
        runCurrent()
        advanceTimeBy(1_000L)
        runCurrent()

        assertEquals(2, runs)
        assertEquals(listOf("tick failed"), warnings)

        job.cancel()
        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals(2, runs)
    }
}
