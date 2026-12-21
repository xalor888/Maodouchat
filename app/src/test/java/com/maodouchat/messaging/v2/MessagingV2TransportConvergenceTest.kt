package com.maodouchat.messaging.v2

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import kotlin.test.assertFailsWith

class MessagingV2TransportConvergenceTest {

    @Test
    fun `runs inbox then outbox then user_events in order`() = runTest {
        val order = mutableListOf<String>()

        convergeTransportStages(
            syncInbox = { order += INBOX_STAGE },
            flushOutbox = { order += OUTBOX_STAGE },
            onDeferred = { stage, error -> error("unexpected deferral for $stage: $error") },
            syncUserEvents = { order += USER_EVENTS_STAGE },
        )

        assertEquals(listOf(INBOX_STAGE, OUTBOX_STAGE, USER_EVENTS_STAGE), order)
    }

    @Test
    fun `omitting syncUserEvents preserves legacy two-stage order`() = runTest {
        val order = mutableListOf<String>()

        convergeTransportStages(
            syncInbox = { order += INBOX_STAGE },
            flushOutbox = { order += OUTBOX_STAGE },
            onDeferred = { stage, error -> error("unexpected deferral for $stage: $error") },
        )

        assertEquals(listOf(INBOX_STAGE, OUTBOX_STAGE), order)
    }

    @Test
    fun `user_events failure is deferred without affecting inbox or outbox`() = runTest {
        val completed = mutableListOf<String>()
        val deferred = mutableListOf<String>()

        convergeTransportStages(
            syncInbox = { completed += INBOX_STAGE },
            flushOutbox = { completed += OUTBOX_STAGE },
            onDeferred = { stage, _ -> deferred += stage },
            syncUserEvents = { throw IOException("DEVICE_NOT_READY") },
        )

        assertEquals(listOf(INBOX_STAGE, OUTBOX_STAGE), completed)
        assertEquals(listOf(USER_EVENTS_STAGE), deferred)
    }

    @Test
    fun `inbox and outbox failures do not block user_events stage`() = runTest {
        var userEventsRan = false
        val deferred = mutableListOf<String>()

        convergeTransportStages(
            syncInbox = { throw IOException("inbox down") },
            flushOutbox = { throw IOException("outbox down") },
            onDeferred = { stage, _ -> deferred += stage },
            syncUserEvents = { userEventsRan = true },
        )

        assertEquals(true, userEventsRan)
        assertEquals(listOf(INBOX_STAGE, OUTBOX_STAGE), deferred)
    }

    @Test
    fun `cancellation from user_events is rethrown instead of deferred`() = runTest {
        assertFailsWith<CancellationException> {
            convergeTransportStages(
                syncInbox = {},
                flushOutbox = {},
                onDeferred = { stage, _ -> error("cancellation must not be deferred: $stage") },
                syncUserEvents = { throw CancellationException("runtime stopped") },
            )
        }
    }
}
