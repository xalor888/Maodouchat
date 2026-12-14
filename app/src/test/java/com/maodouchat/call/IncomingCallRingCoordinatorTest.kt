package com.maodouchat.call

import com.maodouchat.domain.calls.PendingIncomingCall
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class IncomingCallRingCoordinatorTest {

    private val dispatcher = StandardTestDispatcher()

    private class Harness(
        var ownerId: String = "owner-1",
        var mayContinue: Boolean = true,
        var localName: String? = null,
        var remoteGate: CompletableDeferred<String?>? = null,
    ) {
        var pending: PendingIncomingCall? = null
        val systemCalls = mutableListOf<Triple<String, String, Boolean>>()
        var navigations = 0

        val coordinator = IncomingCallRingCoordinator(
            currentOwnerUserId = { ownerId },
            sessionMayContinue = { mayContinue },
            localCallerName = { localName },
            remoteCallerName = { _, _ -> remoteGate?.await() },
            setPending = { pending = it },
            peekPending = { pending },
            placeSystemCall = { name, callId, isVideo ->
                systemCalls += Triple(name, callId, isVideo)
            },
            navigate = { navigations += 1 },
        )
    }

    private suspend fun ring(harness: Harness, scope: CoroutineScope, token: String = "tok"): Job? =
        harness.coordinator.ring(
            scope = scope,
            fromUserId = "u2",
            offerSdp = "v=0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\n",
            callId = "call-1",
            groupId = "",
            groupMemberIds = emptyList(),
            token = token,
        )

    @Test
    fun `local name and navigation happen while remote lookup stays suspended`() = runTest(dispatcher) {
        val gate = CompletableDeferred<String?>()
        val harness = Harness(localName = "本地昵称", remoteGate = gate)
        val scope = CoroutineScope(dispatcher + Job())

        val ringJob = launch { ring(harness, scope) }
        runCurrent()

        assertEquals("本地昵称", harness.pending?.contactName)
        assertEquals(listOf(Triple("本地昵称", "call-1", false)), harness.systemCalls)
        assertEquals(1, harness.navigations)
        assertTrue(ringJob.isCompleted)

        advanceUntilIdle()
        assertEquals("本地昵称", harness.pending?.contactName)

        gate.complete(null)
        advanceUntilIdle()
    }

    @Test
    fun `missing local name uses fromUserId until remote backfill arrives`() = runTest(dispatcher) {
        val gate = CompletableDeferred<String?>()
        val harness = Harness(localName = null, remoteGate = gate)
        val scope = CoroutineScope(dispatcher + Job())

        val ringJob = launch { ring(harness, scope) }
        runCurrent()

        assertEquals("u2", harness.pending?.contactName)
        assertEquals(listOf(Triple("u2", "call-1", false)), harness.systemCalls)
        assertEquals(1, harness.navigations)
        val receivedAt = harness.pending?.receivedAtMillis
        assertTrue(ringJob.isCompleted)

        advanceUntilIdle()
        gate.complete("网络昵称")
        advanceUntilIdle()

        assertEquals("网络昵称", harness.pending?.contactName)
        assertEquals("call-1", harness.pending?.callId)
        assertEquals(receivedAt, harness.pending?.receivedAtMillis)
        assertEquals(1, harness.systemCalls.size)
    }

    @Test
    fun `account switch discards late remote name`() = runTest(dispatcher) {
        val gate = CompletableDeferred<String?>()
        val harness = Harness(localName = null, remoteGate = gate)
        val scope = CoroutineScope(dispatcher + Job())

        val ringJob = launch { ring(harness, scope) }
        runCurrent()
        assertEquals("u2", harness.pending?.contactName)
        assertTrue(ringJob.isCompleted)
        advanceUntilIdle()

        harness.ownerId = "owner-2"
        gate.complete("网络昵称")
        advanceUntilIdle()

        assertEquals("u2", harness.pending?.contactName)
    }

    @Test
    fun `remote cancellation propagates without changing pending name`() = runTest(dispatcher) {
        val gate = CompletableDeferred<String?>()
        val harness = Harness(localName = null, remoteGate = gate)
        val scope = CoroutineScope(dispatcher + Job())

        var backfill: Job? = null
        val ringJob = launch { backfill = ring(harness, scope) }
        runCurrent()
        assertEquals("u2", harness.pending?.contactName)
        assertNotNull(backfill)
        val backfillJob = backfill ?: error("missing backfill job")
        assertTrue(ringJob.isCompleted)
        advanceUntilIdle()
        assertFalse(backfillJob.isCompleted)

        gate.cancel(CancellationException("switch-mid-lookup"))
        advanceUntilIdle()

        assertTrue(backfillJob.isCancelled)
        assertEquals("u2", harness.pending?.contactName)
    }
}
