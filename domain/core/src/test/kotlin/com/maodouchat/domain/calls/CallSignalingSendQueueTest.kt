package com.maodouchat.domain.calls

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CallSignalingSendQueueTest {

    private val dispatcher = StandardTestDispatcher()

    @Test
    fun `same target executes strictly in allocation order even when first send blocks`() = runTest(dispatcher) {
        val cursor = CallSignalingOutboundCursor().apply { begin(10L) }
        val queue = CallSignalingSendQueue(this, cursor)
        val firstGate = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        val sequences = mutableListOf<Long>()

        queue.submit("c1", "u1", "offer") { ticket ->
            events += "start-1"
            sequences += ticket.sequence
            firstGate.await()
            events += "end-1"
        }
        queue.submit("c1", "u1", "ice") { ticket ->
            events += "start-2"
            sequences += ticket.sequence
            events += "end-2"
        }
        queue.submit("c1", "u1", "hangup") { ticket ->
            events += "start-3"
            sequences += ticket.sequence
            events += "end-3"
        }

        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("start-1"), events)

        firstGate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(
            listOf("start-1", "end-1", "start-2", "end-2", "start-3", "end-3"),
            events,
        )
        assertEquals(listOf(1L, 2L, 3L), sequences)
    }

    @Test
    fun `distinct targets execute concurrently`() = runTest(dispatcher) {
        val cursor = CallSignalingOutboundCursor().apply { begin(20L) }
        val queue = CallSignalingSendQueue(this, cursor)
        val blockedTarget = CompletableDeferred<Unit>()
        val completed = mutableListOf<String>()

        queue.submit("c1", "u1", "offer") {
            blockedTarget.await()
            completed += "c1:u1"
        }
        queue.submit("c1", "u2", "offer") { ticket ->
            assertEquals(1L, ticket.sequence)
            completed += "c1:u2"
        }
        queue.submit("c2", "u1", "offer") { ticket ->
            assertEquals(1L, ticket.sequence)
            completed += "c2:u1"
        }

        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("c1:u2", "c2:u1"), completed)

        blockedTarget.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("c1:u2", "c2:u1", "c1:u1"), completed)
    }

    @Test
    fun `failure in earlier send does not block subsequent send for same target`() = runTest(dispatcher) {
        val errors = mutableListOf<Throwable>()
        val scope = CoroutineScope(
            SupervisorJob() + dispatcher + CoroutineExceptionHandler { _, error -> errors += error },
        )
        val cursor = CallSignalingOutboundCursor().apply { begin(30L) }
        val queue = CallSignalingSendQueue(scope, cursor)
        val delivered = mutableListOf<Long>()

        queue.submit("c1", "u1", "offer") {
            throw IllegalStateException("boom")
        }
        queue.submit("c1", "u1", "ice") { ticket ->
            delivered += ticket.sequence
        }

        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(1, errors.size)
        assertTrue(errors.single() is IllegalStateException)
        assertEquals(listOf(2L), delivered)
    }

    @Test
    fun `after draining queue new send executes immediately with next sequence`() = runTest(dispatcher) {
        val cursor = CallSignalingOutboundCursor().apply { begin(40L) }
        val queue = CallSignalingSendQueue(this, cursor)
        val tickets = mutableListOf<Ticket>()

        queue.submit("c1", "u1", "offer") { tickets += it }
        dispatcher.scheduler.advanceUntilIdle()

        queue.submit("c1", "u1", "answer") { tickets += it }
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf(1L, 2L), tickets.map { it.sequence })
        assertEquals(listOf(40L, 40L), tickets.map { it.epoch })
    }
}
