package com.maodouchat.di

import com.maodouchat.core.model.IncomingCallWake
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppGraphAndSessionComponentTest {

    @Test
    fun `SessionGenerationCounter increments atomically under contention`() {
        val counter = SessionGenerationCounter()
        val threads = 8
        val iterationsPerThread = 2_000
        val startGate = CountDownLatch(1)
        val doneGate = CountDownLatch(threads)
        val executor = Executors.newFixedThreadPool(threads)
        try {
            repeat(threads) {
                executor.execute {
                    startGate.await()
                    repeat(iterationsPerThread) {
                        counter.invalidate()
                    }
                    doneGate.countDown()
                }
            }
            startGate.countDown()
            assertTrue(doneGate.await(10, TimeUnit.SECONDS))
        } finally {
            executor.shutdownNow()
        }
        assertEquals((threads * iterationsPerThread).toLong(), counter.current())
    }

    @Test
    fun `AppGraph pending navigation slots assign generation monotonic requestId and CAS consume`() = runTest {
        val generation = SessionGenerationCounter()
        generation.invalidate()
        val graph = AppGraph(sessionGenerationProvider = generation::current)

        graph.emitIncomingCallWake(IncomingCallWake(callId = "call-1", sessionGeneration = 0L))
        val firstWake = graph.incomingCallWakeEvents.first()
        assertEquals(1L, firstWake.sessionGeneration)
        assertEquals(1L, firstWake.requestId)

        graph.emitIncomingCallWake(IncomingCallWake(callId = "call-2", sessionGeneration = 42L))
        val secondWake = graph.incomingCallWakeEvents.first()
        assertEquals(42L, secondWake.sessionGeneration)
        assertEquals(2L, secondWake.requestId)

        graph.consumeIncomingCallWake(firstWake)
        assertEquals(secondWake, graph.incomingCallWakeEvents.first())
        graph.consumeIncomingCallWake(secondWake)
        assertNull(withTimeoutOrNull(100) { graph.incomingCallWakeEvents.first() })

        generation.invalidate()
        graph.emitOpenMissedCalls(atMillis = 123L)
        val missed = graph.openMissedCallsEvents.first()
        assertEquals(2L, missed.sessionGeneration)
        assertEquals(3L, missed.requestId)
        graph.consumeOpenMissedCalls(missed)
        assertNull(withTimeoutOrNull(100) { graph.openMissedCallsEvents.first() })

        graph.emitOpenContacts(atMillis = 456L)
        val contacts = graph.openContactsEvents.first()
        assertEquals(2L, contacts.sessionGeneration)
        assertEquals(4L, contacts.requestId)
        graph.consumeOpenContacts(contacts)
        assertNull(withTimeoutOrNull(100) { graph.openContactsEvents.first() })
    }

    @Test
    fun `AppGraph chat preview refresh ignores blank ids and stamps generation`() = runTest {
        val generation = SessionGenerationCounter()
        generation.invalidate()
        val graph = AppGraph(sessionGenerationProvider = generation::current)

        val nextEvent = async(start = CoroutineStart.UNDISPATCHED) { graph.chatMessageSentEvents.first() }
        graph.emitChatListPreviewRefresh("   ")
        graph.emitChatListPreviewRefresh("chat-99")

        val event = nextEvent.await()
        assertEquals("chat-99", event.chatId)
        assertTrue(event.forceFromLocal)
        assertEquals(1L, event.sessionGeneration)
    }
}
