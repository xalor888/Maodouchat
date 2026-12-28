package com.maodouchat.network

import com.maodouchat.core.model.WebSocketErrorKind
import com.maodouchat.core.model.WebSocketEvent
import com.maodouchat.core.realtime.NonReplayingEventBus
import com.maodouchat.core.realtime.RealtimeTransport
import com.maodouchat.core.realtime.RealtimeTransportEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharedFlow
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * WebSocket 客户端（单例 + 自动重连）
 */
internal object WebSocketTransport : RealtimeTransport {
    private const val LOG_TAG = "WebSocketClient"
    private val client = HttpClients.webSocket()
    private val eventScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val eventBus = NonReplayingEventBus<RealtimeTransportEvent>(capacity = 64, scope = eventScope)
    override val events: SharedFlow<RealtimeTransportEvent> = eventBus.flow

    private val lifecycle = WebSocketConnectionLifecycle(
        socketFactory = ::openOkHttpSocket,
        tokenSource = PlatformWebSocketTokenSource,
        onEvent = ::postEvent,
        onError = ::emitError,
        onAuthDeath = {
            runCatching {
                ApiService.notifyTokenExpired(TokenManager.getInstanceOrNull()?.getUserId().orEmpty())
            }
        },
        logWarning = { message, cause ->
            if (cause != null) {
                android.util.Log.w(LOG_TAG, message, cause)
            } else {
                android.util.Log.w(LOG_TAG, message)
            }
        },
        json = webSocketTransportJson,
    )

    override fun open(serverUrl: String, accessToken: String, reconnect: Boolean): Long? =
        lifecycle.open(serverUrl, accessToken, reconnect)

    internal fun connect(
        newServerUrl: String,
        newToken: String,
        isReconnect: Boolean = false,
        reconnectSession: Long? = null,
    ): Boolean = lifecycle.connect(newServerUrl, newToken, isReconnect, reconnectSession)

    override fun sendTyping(chatId: String, isTyping: Boolean): Boolean =
        lifecycle.sendTyping(chatId, isTyping)

    override fun sendPresence(foreground: Boolean): Boolean =
        lifecycle.sendPresence(foreground)

    override fun disconnect() {
        lifecycle.disconnect()
    }

    override fun isConnected(): Boolean = lifecycle.isConnected()

    override fun sendRaw(text: String): Boolean = lifecycle.sendRaw(text)

    private fun openOkHttpSocket(
        serverUrl: String,
        accessToken: String,
        callbacks: WebSocketSocketCallbacks,
    ): WebSocketSocketHandle {
        val request = Request.Builder()
            .url(serverUrl)
            .addHeader("Authorization", "Bearer $accessToken")
            .build()
        val socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                callbacks.onOpen(OkHttpWebSocketHandle(webSocket))
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                callbacks.onMessage(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                callbacks.onClosing(OkHttpWebSocketHandle(webSocket), code, reason)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                callbacks.onFailure(t, response?.code, response?.header("Retry-After"))
            }
        })
        return OkHttpWebSocketHandle(socket)
    }

    private fun postEvent(connectionSession: Long, event: WebSocketEvent) {
        eventBus.post(RealtimeTransportEvent(connectionSession, event))
    }

    private fun emitError(
        connectionSession: Long,
        kind: WebSocketErrorKind,
        cause: Throwable,
    ) {
        android.util.Log.w(LOG_TAG, "WebSocket failure: $kind", cause)
        postEvent(connectionSession, WebSocketEvent.Error(kind, cause.message))
    }

    private class OkHttpWebSocketHandle(private val delegate: WebSocket) : WebSocketSocketHandle {
        override fun send(text: String): Boolean = delegate.send(text)
        override fun close(code: Int, reason: String?): Boolean = delegate.close(code, reason)
        override fun cancel() {
            delegate.cancel()
        }
    }

    private object PlatformWebSocketTokenSource : WebSocketTokenSource {
        override fun hasManagedSession(): Boolean = TokenManager.getInstanceOrNull() != null

        override fun currentAccessToken(fallbackToken: String?): String? =
            TokenManager.getInstanceOrNull()?.getToken()?.takeIf(String::isNotBlank)

        override fun accessTokenExpiresAtMs(): Long =
            TokenManager.getInstanceOrNull()?.getAccessTokenExpiresAt() ?: 0L

        override fun isSessionAlive(): Boolean =
            TokenManager.getInstanceOrNull()?.isLoggedIn() == true

        override suspend fun refreshAccessToken(failedToken: String?): String? =
            ApiService.refreshAccessTokenForCurrentSession(failedToken)
    }
}
