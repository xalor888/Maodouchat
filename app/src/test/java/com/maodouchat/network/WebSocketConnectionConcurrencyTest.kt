package com.maodouchat.network

import com.maodouchat.core.model.WebSocketErrorKind
import com.maodouchat.core.model.WebSocketEvent
import java.io.IOException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WebSocketConnectionConcurrencyTest {

    @Test
    fun staleRefreshActionDoesNotHitNetworkOrClobberNewSessionOpenedInErrorCallback() = runTest {
        val refreshCalls = AtomicInteger(0)
        var switchedSession = false
        lateinit var harness: Harness
        harness = createHarness(
            refreshHandler = {
                refreshCalls.incrementAndGet()
                "should-not-be-used"
            },
            onError = { _, _, _ ->
                if (!switchedSession) {
                    switchedSession = true
                    harness.lifecycle.open("wss://example.test/ws", "new-session-token", reconnect = false)
                }
            },
        )

        harness.lifecycle.open("wss://example.test/ws", "old-session-token", reconnect = false)
        val firstSocket = harness.sockets[0]
        firstSocket.triggerOpen()
        firstSocket.triggerFailure(IOException("401"), httpCode = 401)
        runCurrent()

        assertEquals(2, harness.sockets.size)
        assertEquals(0, refreshCalls.get(), "stale 401 recovery must not refresh a newer session")
        harness.sockets[1].triggerOpen()
        assertTrue(harness.lifecycle.isConnected())
        harness.lifecycle.disconnect()
    }

    @Test
    fun disconnectThenImmediateReopenKeepsNewSessionWatchdogAndHeartbeatAlive() = runTest {
        val harness = createHarness()

        harness.lifecycle.open("wss://example.test/ws", "token-1", reconnect = false)
        val firstSocket = harness.sockets[0]
        harness.lifecycle.disconnect()
        assertEquals("signed out", firstSocket.lastCloseReason)

        harness.lifecycle.open("wss://example.test/ws", "token-2", reconnect = false)
        val secondSocket = harness.sockets[1]

        advanceTimeBy(8_000L)
        runCurrent()
        assertTrue(secondSocket.cancelled, "new session watchdog must remain active after prior disconnect")

        harness.lifecycle.disconnect()
        harness.lifecycle.open("wss://example.test/ws", "token-3", reconnect = false)
        val thirdSocket = harness.sockets[2]
        thirdSocket.triggerOpen()

        advanceTimeBy(20_000L)
        runCurrent()
        assertEquals(1, thirdSocket.sentFrames.size)
        assertTrue(thirdSocket.sentFrames[0].contains(""""type":"PING""""))
        harness.lifecycle.disconnect()
    }

    @Test
    fun refreshFailureRetriesWithExponentialBackoffResetsOnOpenAndStopsWhenDead() = runTest {
        var refreshCount = 0
        var alive = true
        var returnToken: String? = null
        val harness = createHarness(
            isSessionAlive = { alive },
            refreshHandler = {
                refreshCount += 1
                returnToken
            },
        )

        harness.lifecycle.open("wss://example.test/ws", "token-1", reconnect = false)
        harness.sockets[0].triggerFailure(IOException("401"), httpCode = 401)
        runCurrent()
        advanceTimeBy(999L)
        runCurrent()
        assertEquals(1, harness.sockets.size)
        advanceTimeBy(1L)
        runCurrent()
        assertEquals(2, harness.sockets.size)

        harness.sockets[1].triggerFailure(IOException("401"), httpCode = 401)
        runCurrent()
        advanceTimeBy(1_999L)
        runCurrent()
        assertEquals(2, harness.sockets.size)
        advanceTimeBy(1L)
        runCurrent()
        assertEquals(3, harness.sockets.size)

        harness.sockets[2].triggerOpen()
        harness.sockets[2].triggerFailure(IOException("401"), httpCode = 401)
        runCurrent()
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(4, harness.sockets.size, "refresh backoff must reset after a successful open")

        alive = false
        returnToken = null
        harness.sockets[3].triggerFailure(IOException("401"), httpCode = 401)
        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(4, harness.sockets.size, "dead session must stop reconnecting after failed refresh")
        assertEquals(0, harness.authDeathCount)
    }

    @Test
    fun supersededRefreshCompletionCannotOverwriteNewSessionEndpoint() = runTest {
        val firstRefresh = CompletableDeferred<String?>()
        var refreshCalls = 0
        val harness = createHarness(
            refreshHandler = {
                refreshCalls += 1
                if (refreshCalls == 1) firstRefresh.await() else "fresh-2"
            },
        )

        harness.lifecycle.open("wss://example.test/ws", "token-1", reconnect = false)
        harness.sockets[0].triggerFailure(IOException("401"), httpCode = 401)
        runCurrent()
        assertEquals(1, refreshCalls)

        harness.lifecycle.open("wss://example.test/ws", "token-2", reconnect = false)
        firstRefresh.complete("stale-refreshed-token")
        advanceTimeBy(30_000L)
        runCurrent()

        assertEquals(listOf("token-1", "token-2"), harness.tokensUsed)
        harness.lifecycle.disconnect()
    }

    @Test
    fun closing1008ConnectionLimitUsesEightSecondBackoffAndRejectsStaleReconnectSession() = runTest {
        val harness = createHarness()
        harness.lifecycle.open("wss://example.test/ws", "token-1", reconnect = false)
        val socket = harness.sockets[0]
        socket.triggerOpen()

        assertFalse(
            harness.lifecycle.connect(
                "wss://example.test/ws",
                "token-1",
                isReconnect = true,
                reconnectSession = 999L,
            ),
        )
        assertTrue(harness.lifecycle.isConnected())

        socket.triggerClosing(1008, "连接数超限")
        advanceTimeBy(7_999L)
        runCurrent()
        assertEquals(1, harness.sockets.size)
        advanceTimeBy(1L)
        runCurrent()
        assertEquals(2, harness.sockets.size)
        harness.lifecycle.disconnect()
    }

    @Test
    fun duplicateAndLateCallbacksAfterTerminationAreIgnored() = runTest {
        val harness = createHarness()
        harness.lifecycle.open("wss://example.test/ws", "token-1", reconnect = false)
        val socket = harness.sockets[0]
        socket.triggerOpen()

        socket.triggerClosing(1008, "账号已退出")
        socket.triggerMessage("""{"type":"POST_DELETED","payload":"{\"postId\":\"p1\"}"}""")
        socket.triggerClosing(1008, "账号已退出")
        socket.triggerFailure(IOException("after auth death"))
        socket.triggerOpen()
        runCurrent()

        assertEquals(1, harness.authDeathCount)
        assertEquals(1, harness.events.count { it.second == WebSocketEvent.Disconnected })
        assertTrue(harness.errors.isEmpty())
        assertFalse(harness.lifecycle.isConnected())
        assertEquals("superseded", socket.lastCloseReason)
    }

    @Test
    fun attemptRegistryEnforcesSinglePhaseAndCancelsHandleReturnedAfterWatchdogTimeout() = runTest {
        val attempts = WebSocketConnectionAttempts(StandardTestDispatcher(testScheduler))
        val started = assertIs<ConnectTransition.Started>(
            attempts.beginConnect("wss://example.test/ws", "token-1", isReconnect = false, reconnectSession = null),
        )
        val attempt = started.attempt
        assertEquals(AttemptPhase.CONNECTING, attempt.phase)
        assertTrue(attempts.markWatchdogTimeout(attempt))
        assertEquals(AttemptPhase.WATCHDOG_TIMED_OUT, attempt.phase)
        assertFalse(attempts.markWatchdogTimeout(attempt))

        val lateHandle = FakeSocket(NoOpCallbacks)
        assertEquals(SocketAttachDisposition.CancelWatchdog, attempts.attachSocketHandle(attempt, lateHandle))

        assertTrue(attempts.markTerminated(attempt))
        assertEquals(AttemptPhase.TERMINATED, attempt.phase)
        assertFalse(attempts.isAttemptConnected(attempt))
        assertFalse(attempts.markOpen(attempt, lateHandle))

        val snapshot = attempts.resetForDisconnect()
        assertNotNull(snapshot.socketToClose)
        assertNull(attempts.currentEndpoint())
        snapshot.parentToCancel.cancel()
    }

    @Test
    fun concurrentOpenDisconnectAndCallbacksFinishWithoutDeadlockOrStrandedConnection() {
        val sockets = Collections.synchronizedList(mutableListOf<FakeSocket>())
        val failures = Collections.synchronizedList(mutableListOf<Throwable>())
        val lifecycle = WebSocketConnectionLifecycle(
            socketFactory = { _, _, callbacks ->
                FakeSocket(callbacks).also(sockets::add)
            },
            tokenSource = SimpleTokenSource(),
            onEvent = { _, _ -> },
            onError = { _, _, _ -> },
            onAuthDeath = {},
        )
        val workers = Executors.newFixedThreadPool(4)
        val startGate = CountDownLatch(1)
        val done = CountDownLatch(4)
        try {
            repeat(4) { threadIndex ->
                workers.execute {
                    try {
                        startGate.await()
                        repeat(100) { step ->
                            when ((threadIndex + step) % 4) {
                                0 -> lifecycle.open("wss://example.test/ws", "token-${step % 3}", reconnect = false)
                                1 -> sockets.lastOrNull()?.triggerOpen()
                                2 -> {
                                    sockets.lastOrNull()?.triggerMessage("""{"type":"PONG","payload":"ok"}""")
                                    lifecycle.sendRaw("ping")
                                }
                                else -> lifecycle.disconnect()
                            }
                        }
                    } catch (error: Throwable) {
                        failures += error
                    } finally {
                        done.countDown()
                    }
                }
            }
            startGate.countDown()
            assertTrue(done.await(10, TimeUnit.SECONDS), "concurrent lifecycle operations deadlocked")
            assertTrue(failures.isEmpty(), "unexpected concurrent failures: $failures")
        } finally {
            lifecycle.disconnect()
            workers.shutdownNow()
        }
        assertFalse(lifecycle.isConnected())
    }

    private fun TestScope.createHarness(
        isSessionAlive: () -> Boolean = { true },
        refreshHandler: suspend (String?) -> String? = { null },
        onError: (Long, WebSocketErrorKind, Throwable) -> Unit = { _, _, _ -> },
    ): Harness {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sockets = mutableListOf<FakeSocket>()
        val tokensUsed = mutableListOf<String>()
        val events = mutableListOf<Pair<Long, WebSocketEvent>>()
        val errors = mutableListOf<Pair<Long, WebSocketErrorKind>>()
        var authDeathCount = 0
        val lifecycle = WebSocketConnectionLifecycle(
            socketFactory = { _, token, callbacks ->
                tokensUsed += token
                FakeSocket(callbacks).also(sockets::add)
            },
            tokenSource = SimpleTokenSource(isSessionAlive, refreshHandler),
            onEvent = { generation, event -> events += generation to event },
            onError = { generation, kind, cause ->
                errors += generation to kind
                onError(generation, kind, cause)
            },
            onAuthDeath = { authDeathCount += 1 },
            clockMs = { testScheduler.currentTime },
            jitterSource = { 0.5 },
            dispatcher = dispatcher,
        )
        return Harness(lifecycle, sockets, tokensUsed, events, errors) { authDeathCount }
    }

    private class Harness(
        val lifecycle: WebSocketConnectionLifecycle,
        val sockets: MutableList<FakeSocket>,
        val tokensUsed: MutableList<String>,
        val events: MutableList<Pair<Long, WebSocketEvent>>,
        val errors: MutableList<Pair<Long, WebSocketErrorKind>>,
        private val authDeathCountProvider: () -> Int,
    ) {
        val authDeathCount: Int get() = authDeathCountProvider()
    }

    private class SimpleTokenSource(
        private val aliveProvider: () -> Boolean = { true },
        private val refreshHandler: suspend (String?) -> String? = { null },
    ) : WebSocketTokenSource {
        override fun hasManagedSession(): Boolean = false
        override fun currentAccessToken(fallbackToken: String?): String? = fallbackToken
        override fun accessTokenExpiresAtMs(): Long = 0L
        override fun isSessionAlive(): Boolean = aliveProvider()
        override suspend fun refreshAccessToken(failedToken: String?): String? = refreshHandler(failedToken)
    }

    private object NoOpCallbacks : WebSocketSocketCallbacks {
        override fun onOpen(socket: WebSocketSocketHandle) = Unit
        override fun onMessage(text: String) = Unit
        override fun onClosing(socket: WebSocketSocketHandle, code: Int, reason: String) = Unit
        override fun onFailure(error: Throwable, httpCode: Int?, retryAfterHeader: String?) = Unit
    }

    private class FakeSocket(
        private val callbacks: WebSocketSocketCallbacks,
    ) : WebSocketSocketHandle {
        val sentFrames = Collections.synchronizedList(mutableListOf<String>())
        @Volatile var lastCloseCode: Int? = null
        @Volatile var lastCloseReason: String? = null
        @Volatile var cancelled = false

        override fun send(text: String): Boolean {
            sentFrames += text
            return true
        }

        override fun close(code: Int, reason: String?): Boolean {
            lastCloseCode = code
            lastCloseReason = reason
            return true
        }

        override fun cancel() {
            cancelled = true
        }

        fun triggerOpen() = callbacks.onOpen(this)
        fun triggerMessage(text: String) = callbacks.onMessage(text)
        fun triggerClosing(code: Int, reason: String) = callbacks.onClosing(this, code, reason)
        fun triggerFailure(error: Throwable, httpCode: Int? = null, retryAfterHeader: String? = null) =
            callbacks.onFailure(error, httpCode, retryAfterHeader)
    }
}
