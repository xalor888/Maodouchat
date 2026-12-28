package com.maodouchat.network

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.assertFailsWith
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

    @Test
    fun prepareRefreshAndDetachForCancelLeaveCancellationToCallerAndDropLateResult() = runTest(dispatcher) {
        val refreshStarted = CompletableDeferred<Unit>()
        val releaseRefresh = CompletableDeferred<String?>()
        val outcomes = mutableListOf<WebSocketRefreshOutcome>()
        val coordinator = coordinator(
            refresh = {
                refreshStarted.complete(Unit)
                releaseRefresh.await()
            },
        )

        val (previous, next) = coordinator.prepareRefresh(
            targetScope = CoroutineScope(dispatcher),
            failedToken = "stale-token",
            onOutcome = { outcomes += it },
        )
        assertEquals(null, previous)
        next.start()
        runCurrent()
        assertTrue(refreshStarted.isCompleted)

        val detached = assertNotNull(coordinator.detachForCancel())
        assertFalse(detached.isCancelled, "detachForCancel must not invoke cancel() while holding locks")
        releaseRefresh.complete("late-token")
        advanceUntilIdle()
        assertTrue(outcomes.isEmpty(), "detached generation must drop late refresh outcomes")
        assertTrue(detached.isCompleted)

        val (_, pending) = coordinator.prepareRefresh(
            targetScope = CoroutineScope(dispatcher),
            failedToken = "stale-token-2",
            onOutcome = { outcomes += it },
        )
        val detachedPending = assertNotNull(coordinator.detachForCancel())
        assertFalse(detachedPending.isCancelled)
        detachedPending.cancel()
        assertTrue(detachedPending.isCancelled)
        assertEquals(pending, detachedPending)
    }

    @Test
    fun reconnectTokenResolverHandlesManagedFreshStaleTransientDeadAndCancellation() = runTest(dispatcher) {
        var nowMs = 1_000L
        var refreshCalls = 0
        var refreshBehavior: suspend (String?) -> String? = { "refreshed-token" }
        var managed = false
        var currentToken: String? = "fallback"
        var expiresAtMs = 0L
        var alive = true
        val tokenSource = object : WebSocketTokenSource {
            override fun hasManagedSession(): Boolean = managed
            override fun currentAccessToken(fallbackToken: String?): String? =
                if (managed) currentToken else fallbackToken
            override fun accessTokenExpiresAtMs(): Long = expiresAtMs
            override fun isSessionAlive(): Boolean = alive
            override suspend fun refreshAccessToken(failedToken: String?): String? {
                refreshCalls += 1
                return refreshBehavior(failedToken)
            }
        }
        val resolver = WebSocketReconnectTokenResolver(tokenSource = tokenSource, clockMs = { nowMs })

        assertEquals(WebSocketReconnectTokenResult.SessionDead, resolver.resolve("   "))
        assertEquals(WebSocketReconnectTokenResult.UseToken("raw"), resolver.resolve("raw"))
        assertEquals(0, refreshCalls)

        managed = true
        currentToken = "fresh"
        expiresAtMs = nowMs + WebSocketTransportDefaults.ACCESS_TOKEN_REFRESH_LEEWAY_MS + 1L
        assertEquals(WebSocketReconnectTokenResult.UseToken("fresh"), resolver.resolve("ignored"))
        assertEquals(0, refreshCalls)

        currentToken = "stale"
        expiresAtMs = nowMs + WebSocketTransportDefaults.ACCESS_TOKEN_REFRESH_LEEWAY_MS
        assertEquals(WebSocketReconnectTokenResult.UseToken("refreshed-token"), resolver.resolve(null))
        assertEquals(1, refreshCalls)

        refreshBehavior = { throw IOException("temporary") }
        alive = true
        assertEquals(WebSocketReconnectTokenResult.UseToken("stale"), resolver.resolve(null))
        assertEquals(2, refreshCalls)

        alive = false
        assertIs<WebSocketReconnectTokenResult.SessionDead>(resolver.resolve(null))
        assertEquals(3, refreshCalls)

        refreshBehavior = { throw CancellationException("cancelled") }
        assertFailsWith<CancellationException> {
            resolver.resolve(null)
        }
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
