package com.maodouchat.network

import com.maodouchat.core.model.WebSocketErrorKind
import com.maodouchat.core.model.WebSocketEvent
import java.io.IOException
import javax.net.ssl.SSLHandshakeException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WebSocketConnectionLifecycleTest {

    @Test
    fun openValidatesTokensReusesSameParamsAndHandlesParameterChanges() = runTest {
        val harness = createHarness()

        assertNull(harness.lifecycle.open("wss://example.test/ws", "   ", reconnect = false))
        assertFalse(harness.lifecycle.connect("wss://example.test/ws", "token-1", isReconnect = true))

        val firstGen = assertNotNull(harness.lifecycle.open("wss://example.test/ws", "token-1", reconnect = false))
        assertEquals(1, harness.sockets.size)
        assertEquals(firstGen, harness.lifecycle.open("wss://example.test/ws", "token-1", reconnect = false))
        assertEquals(1, harness.sockets.size)

        harness.sockets[0].triggerOpen()
        assertTrue(harness.lifecycle.isConnected())
        assertEquals(firstGen, harness.lifecycle.open("wss://example.test/ws", "token-1", reconnect = false))
        assertEquals(1, harness.sockets.size)

        val secondGen = assertNotNull(harness.lifecycle.open("wss://example.test/ws", "token-2", reconnect = false))
        assertNotEquals(firstGen, secondGen)
        assertEquals(2, harness.sockets.size)
        assertEquals(1000, harness.sockets[0].lastCloseCode)
        assertEquals("connection parameters changed", harness.sockets[0].lastCloseReason)
        assertFalse(harness.lifecycle.isConnected())

        harness.lifecycle.disconnect()
    }

    @Test
    fun disconnectClosesSocketAndSupersedesLateOpen() = runTest {
        val harness = createHarness()
        harness.lifecycle.open("wss://example.test/ws", "token-1", reconnect = false)
        val socket = harness.sockets.single()

        harness.lifecycle.disconnect()
        socket.triggerOpen()
        socket.triggerMessage("""{"type":"POST_DELETED","payload":"{\"postId\":\"p1\"}"}""")

        assertFalse(harness.lifecycle.isConnected())
        assertEquals("superseded", socket.lastCloseReason)
        assertTrue(harness.events.isEmpty())
    }

    @Test
    fun socketReturnedAfterDisconnectIsImmediatelyClosedAsSuperseded() = runTest {
        val deferredSockets = mutableListOf<FakeSocket>()
        lateinit var harness: LifecycleHarness
        harness = createHarness(
            socketFactory = { _, _, callbacks ->
                val fake = FakeSocket(callbacks)
                deferredSockets += fake
                harness.lifecycle.disconnect()
                fake
            },
        )

        harness.lifecycle.open("wss://example.test/ws", "token-1", reconnect = false)

        val socket = deferredSockets.single()
        assertEquals(1000, socket.lastCloseCode)
        assertEquals("superseded", socket.lastCloseReason)
        assertFalse(harness.lifecycle.isConnected())
    }

    @Test
    fun sendMethodsRequireConnectedSocketAndSerializeExpectedPayloads() = runTest {
        val harness = createHarness()
        harness.lifecycle.open("wss://example.test/ws", "token-1", reconnect = false)
        val socket = harness.sockets.single()

        assertFalse(harness.lifecycle.sendRaw("raw"))
        assertFalse(harness.lifecycle.sendTyping("chat-1", true))
        assertFalse(harness.lifecycle.sendPresence(true))

        socket.triggerOpen()
        assertTrue(harness.lifecycle.sendRaw("raw"))
        assertTrue(harness.lifecycle.sendTyping("chat-1", true))
        assertTrue(harness.lifecycle.sendPresence(false))
        assertEquals("raw", socket.sentFrames[0])
        assertTrue(socket.sentFrames[1].contains(""""type":"TYPING""""))
        assertTrue(socket.sentFrames[1].contains("chat-1"))
        assertEquals("""{"type":"PRESENCE","payload":"false"}""", socket.sentFrames[2])

        harness.lifecycle.disconnect()
    }

    @Test
    fun watchdogCancelsHungHandshakeAndSchedulesReconnect() = runTest {
        val harness = createHarness()
        harness.lifecycle.open("wss://example.test/ws", "token-1", reconnect = false)
        val firstSocket = harness.sockets.single()

        advanceTimeBy(8_000L)
        runCurrent()
        assertTrue(firstSocket.cancelled)

        firstSocket.triggerFailure(IOException("cancelled"))
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(2, harness.sockets.size)

        harness.lifecycle.disconnect()
    }

    @Test
    fun heartbeatSendsPingKeepsAliveOnTrafficAndCancelsWhenStale() = runTest {
        val harness = createHarness()
        harness.lifecycle.open("wss://example.test/ws", "token-1", reconnect = false)
        val socket = harness.sockets.single()
        socket.triggerOpen()

        advanceTimeBy(20_000L)
        runCurrent()
        assertEquals(1, socket.sentFrames.size)
        assertTrue(socket.sentFrames[0].contains(""""type":"PING""""))

        socket.triggerMessage("""{"type":"PONG","payload":"ok"}""")
        advanceTimeBy(20_000L)
        runCurrent()
        assertFalse(socket.cancelled)
        assertEquals(2, socket.sentFrames.size)

        advanceTimeBy(20_000L)
        runCurrent()
        assertTrue(socket.cancelled)

        harness.lifecycle.disconnect()
    }

    @Test
    fun closing1008ExpiredRefreshesOnceAndIgnoresDuplicateOnFailure() = runTest {
        val harness = createHarness(
            refreshHandler = { failed ->
                assertEquals("old-token", failed)
                "fresh-token"
            },
        )
        harness.lifecycle.open("wss://example.test/ws", "old-token", reconnect = false)
        val firstSocket = harness.sockets.single()
        firstSocket.triggerOpen()

        firstSocket.triggerClosing(1008, "会话已过期")
        firstSocket.triggerFailure(IOException("eof after close"))
        runCurrent()
        advanceTimeBy(1_000L)
        runCurrent()

        assertEquals(2, harness.sockets.size)
        assertEquals("fresh-token", harness.tokensUsed[1])
        assertEquals(1, harness.events.count { it.second == WebSocketEvent.Disconnected })
        assertTrue(harness.errors.isEmpty())

        harness.lifecycle.disconnect()
    }

    @Test
    fun closing1008AuthDeathStopsReconnectAndNotifiesOnce() = runTest {
        val harness = createHarness()
        harness.lifecycle.open("wss://example.test/ws", "old-token", reconnect = false)
        val socket = harness.sockets.single()
        socket.triggerOpen()

        socket.triggerClosing(1008, "账号已退出")
        socket.triggerFailure(IOException("eof after close"))
        advanceTimeBy(60_000L)
        runCurrent()

        assertEquals(1, harness.authDeathCount)
        assertEquals(1, harness.sockets.size)
        assertEquals(1, harness.events.count { it.second == WebSocketEvent.Disconnected })
    }

    @Test
    fun failure401And429AndSslFollowRecoveryPolicy() = runTest {
        val refreshHarness = createHarness(refreshHandler = { "rotated-token" })
        refreshHarness.lifecycle.open("wss://example.test/ws", "token-1", reconnect = false)
        refreshHarness.sockets.single().triggerFailure(IOException("401"), httpCode = 401)
        runCurrent()
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(listOf("token-1", "rotated-token"), refreshHarness.tokensUsed)
        refreshHarness.lifecycle.disconnect()

        val limitHarness = createHarness()
        limitHarness.lifecycle.open("wss://example.test/ws", "token-1", reconnect = false)
        limitHarness.sockets.single().triggerFailure(IOException("429"), httpCode = 429, retryAfterHeader = "5")
        advanceTimeBy(4_999L)
        runCurrent()
        assertEquals(1, limitHarness.sockets.size)
        advanceTimeBy(1L)
        runCurrent()
        assertEquals(2, limitHarness.sockets.size)
        limitHarness.lifecycle.disconnect()

        val sslHarness = createHarness()
        sslHarness.lifecycle.open("wss://example.test/ws", "token-1", reconnect = false)
        sslHarness.sockets.single().triggerFailure(SSLHandshakeException("cert"))
        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(1, sslHarness.sockets.size)
        assertEquals(WebSocketErrorKind.CONNECTION, sslHarness.errors.single().second)
    }

    @Test
    fun flappingConnectionsDoNotResetAttemptsUntilStableFor30Seconds() = runTest {
        val harness = createHarness()
        harness.lifecycle.open("wss://example.test/ws", "token-1", reconnect = false)

        repeat(20) { index ->
            val socket = harness.sockets[index]
            socket.triggerOpen()
            socket.triggerFailure(IOException("flap-$index"))
            advanceTimeBy(1_000L)
            runCurrent()
        }
        assertEquals(21, harness.sockets.size)

        harness.sockets.last().triggerFailure(IOException("still-flapping"))
        advanceTimeBy(59_999L)
        runCurrent()
        assertEquals(21, harness.sockets.size)
        advanceTimeBy(1L)
        runCurrent()
        assertEquals(22, harness.sockets.size)

        harness.sockets.last().triggerOpen()
        advanceTimeBy(30_000L)
        runCurrent()
        harness.sockets.last().triggerFailure(IOException("drop-after-stable"))
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(23, harness.sockets.size)

        harness.lifecycle.disconnect()
    }

    @Test
    fun reconnectRefreshesStaleManagedTokenAndDoesNotFallbackWhenLoggedOut() = runTest {
        val staleTokenSource = FakeTokenSource(
            managed = true,
            token = "stale-token",
            expiresAtMs = 10_000L,
            alive = true,
            refreshHandler = { "new-managed-token" },
        )
        val refreshHarness = createHarness(tokenSource = staleTokenSource)
        refreshHarness.lifecycle.open("wss://example.test/ws", "stale-token", reconnect = false)
        refreshHarness.sockets.single().triggerFailure(IOException("drop"))
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals("new-managed-token", refreshHarness.tokensUsed.last())
        refreshHarness.lifecycle.disconnect()

        val loggedOutSource = FakeTokenSource(
            managed = true,
            token = null,
            expiresAtMs = 0L,
            alive = false,
        )
        val logoutHarness = createHarness(tokenSource = loggedOutSource)
        logoutHarness.lifecycle.open("wss://example.test/ws", "old-token", reconnect = false)
        logoutHarness.sockets.single().triggerFailure(IOException("drop"))
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(1, logoutHarness.sockets.size)
    }

    @Test
    fun reconnectKeepsTokenOnTransientRefreshFailureAndHandlesConnectException() = runTest {
        val transientSource = FakeTokenSource(
            managed = true,
            token = "still-usable",
            expiresAtMs = 5_000L,
            alive = true,
            refreshHandler = { throw IOException("offline") },
        )
        val harness = createHarness(tokenSource = transientSource)
        harness.lifecycle.open("wss://example.test/ws", "still-usable", reconnect = false)
        harness.sockets.single().triggerFailure(IOException("drop"))
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(2, harness.sockets.size)
        assertEquals("still-usable", harness.tokensUsed.last())
        harness.lifecycle.disconnect()

        var shouldThrow = true
        lateinit var throwHarness: LifecycleHarness
        throwHarness = createHarness(
            socketFactory = { _, _, callbacks ->
                if (shouldThrow) {
                    shouldThrow = false
                    throw IllegalStateException("boom")
                }
                FakeSocket(callbacks).also { throwHarness.sockets += it }
            },
        )
        throwHarness.lifecycle.open("wss://example.test/ws", "token-1", reconnect = false)
        assertEquals(WebSocketErrorKind.CONNECTION, throwHarness.errors.single().second)
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(1, throwHarness.sockets.size)
        throwHarness.lifecycle.disconnect()
    }

    @Test
    fun reconnectPropagatesCancellationExceptionWithoutStoppingNewSession() = runTest {
        val cancellingSource = FakeTokenSource(
            managed = true,
            token = "stale",
            expiresAtMs = 5_000L,
            alive = false,
            refreshHandler = { throw CancellationException("cancelled") },
        )
        val harness = createHarness(tokenSource = cancellingSource)
        harness.lifecycle.open("wss://example.test/ws", "stale", reconnect = false)
        harness.sockets.single().triggerFailure(IOException("drop"))
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(1, harness.sockets.size)

        val freshSourceToken = "fresh-session-token"
        cancellingSource.token = freshSourceToken
        cancellingSource.expiresAtMs = 0L
        cancellingSource.alive = true
        harness.lifecycle.open("wss://example.test/ws", freshSourceToken, reconnect = false)
        harness.sockets.last().triggerOpen()
        assertTrue(harness.lifecycle.isConnected())
        harness.lifecycle.disconnect()
    }

    private fun TestScope.createHarness(
        refreshHandler: suspend (String?) -> String? = { null },
        tokenSource: FakeTokenSource = FakeTokenSource(managed = false, refreshHandler = refreshHandler),
        socketFactory: ((String, String, WebSocketSocketCallbacks) -> WebSocketSocketHandle)? = null,
    ): LifecycleHarness {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sockets = mutableListOf<FakeSocket>()
        val tokensUsed = mutableListOf<String>()
        val events = mutableListOf<Pair<Long, WebSocketEvent>>()
        val errors = mutableListOf<Pair<Long, WebSocketErrorKind>>()
        var authDeathCount = 0
        val lifecycle = WebSocketConnectionLifecycle(
            socketFactory = { url, token, callbacks ->
                tokensUsed += token
                if (socketFactory != null) {
                    socketFactory(url, token, callbacks)
                } else {
                    FakeSocket(callbacks).also(sockets::add)
                }
            },
            tokenSource = tokenSource,
            onEvent = { generation, event -> events += generation to event },
            onError = { generation, kind, _ -> errors += generation to kind },
            onAuthDeath = { authDeathCount += 1 },
            clockMs = { testScheduler.currentTime },
            jitterSource = { 0.5 },
            dispatcher = dispatcher,
        )
        return LifecycleHarness(
            lifecycle = lifecycle,
            sockets = sockets,
            tokensUsed = tokensUsed,
            events = events,
            errors = errors,
            authDeathCountProvider = { authDeathCount },
        )
    }

    private class LifecycleHarness(
        val lifecycle: WebSocketConnectionLifecycle,
        val sockets: MutableList<FakeSocket>,
        val tokensUsed: MutableList<String>,
        val events: MutableList<Pair<Long, WebSocketEvent>>,
        val errors: MutableList<Pair<Long, WebSocketErrorKind>>,
        private val authDeathCountProvider: () -> Int,
    ) {
        val authDeathCount: Int get() = authDeathCountProvider()
    }

    private class FakeTokenSource(
        private val managed: Boolean,
        var token: String? = null,
        var expiresAtMs: Long = 0L,
        var alive: Boolean = true,
        private val refreshHandler: suspend (String?) -> String? = { null },
    ) : WebSocketTokenSource {
        override fun hasManagedSession(): Boolean = managed
        override fun currentAccessToken(fallbackToken: String?): String? = if (managed) token else fallbackToken
        override fun accessTokenExpiresAtMs(): Long = expiresAtMs
        override fun isSessionAlive(): Boolean = alive
        override suspend fun refreshAccessToken(failedToken: String?): String? = refreshHandler(failedToken)
    }

    private class FakeSocket(
        private val callbacks: WebSocketSocketCallbacks,
    ) : WebSocketSocketHandle {
        val sentFrames = mutableListOf<String>()
        var lastCloseCode: Int? = null
        var lastCloseReason: String? = null
        var cancelled = false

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

        fun triggerOpen() {
            callbacks.onOpen(this)
        }

        fun triggerMessage(text: String) {
            callbacks.onMessage(text)
        }

        fun triggerClosing(code: Int, reason: String) {
            callbacks.onClosing(this, code, reason)
        }

        fun triggerFailure(error: Throwable, httpCode: Int? = null, retryAfterHeader: String? = null) {
            callbacks.onFailure(error, httpCode, retryAfterHeader)
        }
    }
}
