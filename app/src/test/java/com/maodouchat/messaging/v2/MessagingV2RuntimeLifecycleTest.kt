package com.maodouchat.messaging.v2

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class MessagingV2RuntimeLifecycleTest {

    @Test
    fun `start is idempotent and stop rejects stale generations`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = backgroundScope
        val startedGenerations = mutableListOf<Long>()
        val syncGenerations = mutableListOf<Long>()
        val resetCount = AtomicInteger(0)
        val lifecycle = MessagingV2RuntimeLifecycle(
            scope = launchChildScope(dispatcher, scope.coroutineContext),
            pollIntervalMs = 60_000L,
            onSync = { generation ->
                syncGenerations += generation
                false
            },
            onResetState = { resetCount.incrementAndGet() },
            onStarted = { startedGenerations += it },
        )

        assertTrue(lifecycle.start { })
        assertFalse(lifecycle.start { })
        assertEquals(listOf(1L), startedGenerations)
        runCurrent()
        assertEquals(listOf(1L), syncGenerations)

        lifecycle.stop()
        assertFalse(lifecycle.isStarted())
        assertNull(lifecycle.activeGeneration())
        assertTrue(resetCount.get() >= 2)

        lifecycle.syncOnce(1L)
        lifecycle.wake(1L)
        runCurrent()
        assertEquals(listOf(1L), syncGenerations)

        assertTrue(lifecycle.start { })
        assertEquals(listOf(1L, 3L), startedGenerations)
        runCurrent()
        assertEquals(listOf(1L, 3L), syncGenerations)
        lifecycle.stop()
    }

    @Test
    fun `wake coalesces burst requests into one follow-up pass`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = launchChildScope(dispatcher, backgroundScope.coroutineContext)
        val syncRuns = AtomicInteger(0)
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val lifecycle = MessagingV2RuntimeLifecycle(
            scope = scope,
            pollIntervalMs = 60_000L,
            onSync = {
                val run = syncRuns.incrementAndGet()
                if (run == 1) {
                    firstEntered.complete(Unit)
                    releaseFirst.await()
                }
                false
            },
        )

        lifecycle.start { }
        runCurrent()
        firstEntered.await()

        repeat(10) { lifecycle.wake() }
        releaseFirst.complete(Unit)
        runCurrent()
        advanceTimeBy(1L)
        runCurrent()

        assertEquals(2, syncRuns.get())
        lifecycle.stop()
    }

    @Test
    fun `wake from runExclusive runs after exclusive lock releases without deadlocking`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = launchChildScope(dispatcher, backgroundScope.coroutineContext)
        val events = mutableListOf<String>()
        val syncCount = AtomicInteger(0)
        val lifecycle = MessagingV2RuntimeLifecycle(
            scope = scope,
            pollIntervalMs = 60_000L,
            onSync = {
                val run = syncCount.incrementAndGet()
                events += "sync:$run"
                false
            },
        )

        lifecycle.start { }
        runCurrent()
        assertEquals(listOf("sync:1"), events)

        lifecycle.runExclusive {
            events += "exclusive:start"
            lifecycle.wake()
            events += "exclusive:end"
        }
        runCurrent()

        assertEquals(listOf("sync:1", "exclusive:start", "exclusive:end", "sync:2"), events)
        lifecycle.stop()
    }

    @Test
    fun `stop cancels tracked scoped side effects and waits for in-flight exclusive block`() = runTest {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val sideEffectCancelled = CompletableDeferred<Unit>()
        val lifecycle = MessagingV2RuntimeLifecycle(
            scope = kotlinx.coroutines.CoroutineScope(SupervisorJob() + Dispatchers.Default),
            pollIntervalMs = 60_000L,
            onSync = { false },
        )

        lifecycle.start { generation ->
            lifecycle.launchScoped(generation) {
                try {
                    awaitCancellation()
                } finally {
                    sideEffectCancelled.complete(Unit)
                }
            }
        }
        val exclusiveJob = launch(Dispatchers.Default) {
            lifecycle.runExclusive {
                entered.complete(Unit)
                release.await()
            }
        }
        entered.await()

        val stopFinished = AtomicInteger(0)
        val stopJob = async(Dispatchers.Default) {
            lifecycle.stop()
            stopFinished.set(1)
        }
        withContext(Dispatchers.Default) {
            sideEffectCancelled.await()
            delay(20L)
            assertEquals(0, stopFinished.get())
            release.complete(Unit)
            stopJob.await()
            exclusiveJob.join()
        }
        assertEquals(1, stopFinished.get())
        assertFalse(lifecycle.isStarted())
    }

    @Test
    fun `stop while already stopped still waits for in-flight exclusive work`() = runTest {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val resetCount = AtomicInteger(0)
        val lifecycle = MessagingV2RuntimeLifecycle(
            scope = kotlinx.coroutines.CoroutineScope(SupervisorJob() + Dispatchers.Default),
            pollIntervalMs = 60_000L,
            onSync = { false },
            onResetState = { resetCount.incrementAndGet() },
        )

        val exclusiveJob = launch(Dispatchers.Default) {
            lifecycle.runExclusive {
                entered.complete(Unit)
                release.await()
            }
        }
        entered.await()

        val stopFinished = AtomicInteger(0)
        val stopJob = async(Dispatchers.Default) {
            lifecycle.stop()
            stopFinished.set(1)
        }
        withContext(Dispatchers.Default) {
            delay(20L)
            assertEquals(0, stopFinished.get())
            release.complete(Unit)
            stopJob.await()
            exclusiveJob.join()
        }
        assertEquals(1, stopFinished.get())
        assertEquals(2, resetCount.get())
    }

    @Test
    fun `onSync returning true triggers one coalesced follow-up pass after lock release`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = launchChildScope(dispatcher, backgroundScope.coroutineContext)
        val runs = AtomicInteger(0)
        val lifecycle = MessagingV2RuntimeLifecycle(
            scope = scope,
            pollIntervalMs = 60_000L,
            onSync = { runs.incrementAndGet() == 1 },
        )

        lifecycle.start { }
        runCurrent()
        assertEquals(2, runs.get())
        advanceTimeBy(59_999L)
        runCurrent()
        assertEquals(2, runs.get())
        advanceTimeBy(1L)
        runCurrent()
        assertEquals(3, runs.get())
        lifecycle.stop()
    }

    @Test
    fun `syncNow skips when runtime is stopped`() = runTest {
        var skipped = 0
        var synced = 0
        val lifecycle = MessagingV2RuntimeLifecycle(
            scope = backgroundScope,
            pollIntervalMs = 60_000L,
            onSync = {
                synced++
                false
            },
            onSyncSkipped = { skipped++ },
        )

        lifecycle.syncNow()
        assertEquals(1, skipped)
        assertEquals(0, synced)
    }

    private fun launchChildScope(
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
        parentContext: kotlin.coroutines.CoroutineContext,
    ): kotlinx.coroutines.CoroutineScope =
        kotlinx.coroutines.CoroutineScope(parentContext + dispatcher)
}
