package com.maodouchat.domain.calls

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CallIceRecoveryTest {

    private class Fixture {
        val gate = CallSessionGate()
        var activeSession = gate.begin()
        val machine = CallSessionMachine()
        var state = CallUiState(callState = CallState.CONNECTED)
        var ending = false
        var timersStarted = 0
        var restarts = 0
        val giveUps = mutableListOf<String>()

        fun recovery(scope: CoroutineScope) = CallIceRecovery(
            scope = scope,
            endingCall = { ending },
            callSessionMachine = machine,
            activeDomainSession = { activeSession },
            startTimers = { timersStarted++ },
            activeCallSession = { activeSession },
            callSessionGate = gate,
            updateState = { transform -> state = transform(state) },
            currentState = { state },
            onIceGiveUp = { giveUps += it },
            text = { message, _ -> message.name },
            restartIce = { restarts++ },
        )
    }

    @Test
    fun recoveredMarksConnectedAndStartsTimers() = runTest {
        val f = Fixture()
        f.state = CallUiState(callState = CallState.CONNECTED, networkReconnecting = true, errorMessage = "x", isInitializing = true)
        f.recovery(this).onIceConnectionChange(true)
        advanceUntilIdle()
        assertEquals(CallState.CONNECTED, f.state.callState)
        assertFalse(f.state.networkReconnecting)
        assertNull(f.state.errorMessage)
        assertFalse(f.state.isInitializing)
        assertEquals(1, f.timersStarted)
    }

    @Test
    fun disconnectedWhenNotConnectedIsNoop() = runTest {
        val f = Fixture()
        f.state = CallUiState(callState = CallState.IDLE)
        f.recovery(this).onIceConnectionChange(false)
        advanceUntilIdle()
        assertFalse(f.state.networkReconnecting)
        assertTrue(f.giveUps.isEmpty())
    }

    @Test
    fun disconnectedStartsGraceThenGivesUp() = runTest {
        val f = Fixture()
        val r = f.recovery(this)
        r.onIceConnectionChange(false)
        assertTrue(f.state.networkReconnecting)
        // advanceTimeBy 只跑到期时间严格早于目标点的任务；恰好到期的 delay 需再泵一次。
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(listOf("NETWORK_DISCONNECTED"), f.giveUps)
    }

    @Test
    fun failedRestartsTwiceThenGivesUp() = runTest {
        val f = Fixture()
        val r = f.recovery(this)
        r.onIceConnectionFailed()
        assertEquals(1, f.restarts)
        assertTrue(f.state.networkReconnecting)
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(2, f.restarts)
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(2, f.restarts)
        assertEquals(listOf("NETWORK_DISCONNECTED"), f.giveUps)
    }

    @Test
    fun failedWhenIdleIsNoop() = runTest {
        val f = Fixture()
        f.state = CallUiState(callState = CallState.IDLE)
        f.recovery(this).onIceConnectionFailed()
        advanceUntilIdle()
        assertEquals(0, f.restarts)
        assertTrue(f.giveUps.isEmpty())
    }

    @Test
    fun cancelStopsGraceJob() = runTest {
        val f = Fixture()
        val r = f.recovery(this)
        r.onIceConnectionChange(false)
        r.cancel()
        advanceTimeBy(10_000)
        assertTrue(f.giveUps.isEmpty())
    }

    @Test
    fun failedRetryFromReplacedCallDoesNotTouchNewSession() = runTest {
        val f = Fixture()
        val r = f.recovery(this)
        r.onIceConnectionFailed()
        assertEquals(1, f.restarts)
        assertTrue(f.state.networkReconnecting)

        // 旧通话在重试宽限期内被新通话取代：session 世代前进、attempts 归零，
        // 新通话同样 CONNECTED 且 networkReconnecting——唯一能拦住旧任务的是会话快照。
        val staleSession = f.activeSession
        f.activeSession = f.gate.begin()
        assertFalse(f.gate.isCurrent(staleSession))
        r.resetAttempts()
        f.state = CallUiState(callState = CallState.CONNECTED, networkReconnecting = true)

        advanceTimeBy(ICE_RESTART_INTERVAL_MS)
        runCurrent()
        assertEquals(1, f.restarts)
        assertTrue(f.giveUps.isEmpty())

        // 旧任务继续留在 scope 里：再多推两轮也不得把新通话推到 giveUp。
        advanceTimeBy(ICE_RESTART_INTERVAL_MS * 2)
        runCurrent()
        assertEquals(1, f.restarts)
        assertTrue(f.giveUps.isEmpty())
    }

    @Test
    fun cancelRacingWithDisconnectCallbackLeavesNoActiveGiveUpJob() = runTest {
        val gate = CallSessionGate()
        val session = gate.begin()
        var state = CallUiState(callState = CallState.CONNECTED)
        val giveUps = mutableListOf<String>()
        val enteredUpdate = CountDownLatch(1)
        val cancelFinished = CountDownLatch(1)
        val firstUpdate = AtomicBoolean(true)
        val recovery = CallIceRecovery(
            scope = this,
            endingCall = { false },
            callSessionMachine = CallSessionMachine(),
            activeDomainSession = { session },
            startTimers = {},
            activeCallSession = { session },
            callSessionGate = gate,
            updateState = { transform ->
                // 回调线程已过状态检查、尚未安装宽限 job；主线程此时并发 cancel()。
                if (firstUpdate.compareAndSet(true, false)) {
                    enteredUpdate.countDown()
                    cancelFinished.await(5, TimeUnit.SECONDS)
                }
                state = transform(state)
            },
            currentState = { state },
            onIceGiveUp = { giveUps += it },
            text = { message, _ -> message.name },
            restartIce = {},
        )

        val callback = Thread { recovery.onIceConnectionChange(false) }
        callback.start()
        assertTrue(enteredUpdate.await(5, TimeUnit.SECONDS))
        recovery.cancel()
        cancelFinished.countDown()
        callback.join(5_000)
        assertFalse(callback.isAlive)
        assertTrue(giveUps.isEmpty())

        advanceTimeBy(ICE_RECONNECT_GRACE_MS + 1_000)
        runCurrent()
        assertTrue(giveUps.isEmpty())
    }

    @Test
    fun cancelRacingWithFailedRestartLeavesNoRetryJob() = runTest {
        val gate = CallSessionGate()
        val session = gate.begin()
        var state = CallUiState(callState = CallState.CONNECTED)
        var restarts = 0
        val giveUps = mutableListOf<String>()
        val enteredRestart = CountDownLatch(1)
        val cancelFinished = CountDownLatch(1)
        val firstRestart = AtomicBoolean(true)
        val recovery = CallIceRecovery(
            scope = this,
            endingCall = { false },
            callSessionMachine = CallSessionMachine(),
            activeDomainSession = { session },
            startTimers = {},
            activeCallSession = { session },
            callSessionGate = gate,
            updateState = { transform -> state = transform(state) },
            currentState = { state },
            onIceGiveUp = { giveUps += it },
            text = { message, _ -> message.name },
            restartIce = {
                restarts++
                if (firstRestart.compareAndSet(true, false)) {
                    enteredRestart.countDown()
                    cancelFinished.await(5, TimeUnit.SECONDS)
                }
            },
        )

        val callback = Thread { recovery.onIceConnectionFailed() }
        callback.start()
        assertTrue(enteredRestart.await(5, TimeUnit.SECONDS))
        recovery.cancel()
        cancelFinished.countDown()
        callback.join(5_000)
        assertFalse(callback.isAlive)
        assertEquals(1, restarts)

        advanceTimeBy(ICE_RESTART_INTERVAL_MS + 1_000)
        runCurrent()
        assertEquals(1, restarts)
        assertTrue(giveUps.isEmpty())
    }
}
