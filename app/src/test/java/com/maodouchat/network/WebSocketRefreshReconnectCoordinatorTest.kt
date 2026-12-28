package com.maodouchat.network

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * WebSocket 401/1008 must refresh with the rejected JWT, never reuse it.
 *
 * The coordinator is deliberately transport-free so these tests are pure JVM.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WebSocketRefreshReconnectCoordinatorTest {

    private val dispatcher = UnconfinedTestDispatcher()

    @Test
    fun refreshReceivesRejectedTokenAndReconnectsOnce() = runTest(dispatcher) {
        val refreshedTokens = mutableListOf<String?>()
        val reconnects = mutableListOf<String>()
        val retries = mutableListOf<Long>()
        val coordinator = coordinator(
            refreshedTokens = refreshedTokens,
            reconnects = reconnects,
            retries = retries,
            currentToken = { "rejected-token" },
            refreshResult = { "fresh-token" },
        )

        coordinator.refreshThenReconnect()
        advanceUntilIdle()

        assertEquals(listOf<String?>("rejected-token"), refreshedTokens)
        assertEquals(listOf("fresh-token"), reconnects)
        assertTrue(retries.isEmpty())
    }

    @Test
    fun secondAuthFailureCancelsFirstRefreshAndKeepsOneReconnectChain() = runTest(dispatcher) {
        val firstStarted = CompletableDeferred<Unit>()
        val firstCancelled = CompletableDeferred<Unit>()
        val refreshReturns = CompletableDeferred<String?>()
        val reconnects = mutableListOf<String>()
        var refreshCalls = 0
        val coordinator = coordinator(
            reconnects = reconnects,
            refresh = { _ ->
                refreshCalls += 1
                if (refreshCalls == 1) {
                    firstStarted.complete(Unit)
                    try {
                        refreshReturns.await()
                    } finally {
                        firstCancelled.complete(Unit)
                    }
                } else {
                    "second-token"
                }
            },
        )

        coordinator.refreshThenReconnect()
        runCurrent()
        assertTrue(firstStarted.isCompleted)

        coordinator.refreshThenReconnect()
        runCurrent()

        assertTrue(firstCancelled.isCompleted, "第二次 401 必须先取消上一条刷新链")
        assertEquals(listOf("second-token"), reconnects)
        assertFalse(reconnects.contains("first-token"))
    }

    @Test
    fun cancellingCoordinatorDuringRefreshLeavesNoReconnectJob() = runTest(dispatcher) {
        val refreshStarted = CompletableDeferred<Unit>()
        val releaseRefresh = CompletableDeferred<String?>()
        val reconnects = mutableListOf<String>()
        val coordinator = coordinator(
            reconnects = reconnects,
            refresh = {
                refreshStarted.complete(Unit)
                releaseRefresh.await()
            },
        )

        coordinator.refreshThenReconnect()
        runCurrent()
        assertTrue(refreshStarted.isCompleted)

        coordinator.cancel()
        releaseRefresh.complete("late-token")
        advanceUntilIdle()

        assertTrue(reconnects.isEmpty(), "取消后不得再用晚到的 token 重连")
    }

    @Test
    fun refreshFailuresRequestExponentialBackoffWithoutReconnecting() = runTest(dispatcher) {
        val retries = mutableListOf<Long>()
        val reconnects = mutableListOf<String>()
        val coordinator = coordinator(
            reconnects = reconnects,
            retries = retries,
            refreshResult = { null },
            sessionAlive = { true },
        )

        repeat(3) {
            coordinator.refreshThenReconnect()
            advanceUntilIdle()
        }

        assertEquals(listOf(1_000L, 2_000L, 4_000L), retries)
        assertTrue(reconnects.isEmpty(), "刷新失败只能退避重试，不能直接重连")
    }

    @Test
    fun resetBackoffRestoresInitialRetryDelay() = runTest(dispatcher) {
        val retries = mutableListOf<Long>()
        val coordinator = coordinator(
            retries = retries,
            refreshResult = { null },
            sessionAlive = { true },
        )

        coordinator.refreshThenReconnect()
        advanceUntilIdle()
        coordinator.refreshThenReconnect()
        advanceUntilIdle()
        coordinator.resetBackoff()
        coordinator.refreshThenReconnect()
        advanceUntilIdle()

        assertEquals(listOf(1_000L, 2_000L, 1_000L), retries)
    }

    @Test
    fun sessionDeadFiresWhenRefreshFailsAndSessionIsNoLongerAlive() = runTest(dispatcher) {
        val retries = mutableListOf<Long>()
        val reconnects = mutableListOf<String>()
        var sessionDeadCalls = 0
        val coordinator = WebSocketRefreshReconnectCoordinator(
            scope = { CoroutineScope(dispatcher) },
            shouldReconnect = { true },
            currentAccessToken = { "expired-token" },
            refreshAccessToken = { null },
            isSessionAlive = { false },
            onRefreshedToken = { reconnects += it },
            onRefreshFailureRetry = { retries += it },
            onSessionDead = { sessionDeadCalls += 1 },
        )

        coordinator.refreshThenReconnect()
        advanceUntilIdle()

        assertEquals(1, sessionDeadCalls)
        assertTrue(retries.isEmpty())
        assertTrue(reconnects.isEmpty())
    }

    @Test
    fun supersededRefreshCannotNotifyOrMutateRetryBackoff() = runTest(dispatcher) {
        val firstRefresh = CompletableDeferred<String?>()
        val secondRefresh = CompletableDeferred<String?>()
        val retries = mutableListOf<Long>()
        val reconnects = mutableListOf<String>()
        var calls = 0
        val coordinator = coordinator(
            reconnects = reconnects,
            retries = retries,
            refresh = {
                calls += 1
                if (calls == 1) firstRefresh.await() else secondRefresh.await()
            },
        )

        coordinator.refreshThenReconnect()
        runCurrent()
        coordinator.refreshThenReconnect()
        runCurrent()

        firstRefresh.complete(null)
        runCurrent()
        assertTrue(retries.isEmpty(), "已失效的旧刷新不得推进退避")

        secondRefresh.complete(null)
        advanceUntilIdle()
        assertEquals(listOf(1_000L), retries)
        assertTrue(reconnects.isEmpty())
    }

    private fun coordinator(
        refreshedTokens: MutableList<String?> = mutableListOf(),
        reconnects: MutableList<String> = mutableListOf(),
        retries: MutableList<Long> = mutableListOf(),
        currentToken: () -> String? = { "rejected-token" },
        refreshResult: suspend (String?) -> String? = { "fresh-token" },
        refresh: suspend (String?) -> String? = { failed ->
            refreshedTokens += failed
            refreshResult(failed)
        },
        sessionAlive: () -> Boolean = { true },
    ): WebSocketRefreshReconnectCoordinator = WebSocketRefreshReconnectCoordinator(
        scope = { CoroutineScope(dispatcher) },
        shouldReconnect = { true },
        currentAccessToken = currentToken,
        refreshAccessToken = refresh,
        isSessionAlive = sessionAlive,
        onRefreshedToken = { reconnects += it },
        onRefreshFailureRetry = { retries += it },
        onSessionDead = {},
    )
}
