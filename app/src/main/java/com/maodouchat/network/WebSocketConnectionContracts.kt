package com.maodouchat.network

internal data class WebSocketEndpoint(
    val serverUrl: String,
    val accessToken: String,
)

internal interface WebSocketSocketHandle {
    fun send(text: String): Boolean
    fun close(code: Int, reason: String?): Boolean
    fun cancel()
}

internal interface WebSocketSocketCallbacks {
    fun onOpen(socket: WebSocketSocketHandle)
    fun onMessage(text: String)
    fun onClosing(socket: WebSocketSocketHandle, code: Int, reason: String)
    fun onFailure(error: Throwable, httpCode: Int?, retryAfterHeader: String?)
}

internal interface WebSocketTokenSource {
    fun hasManagedSession(): Boolean
    fun currentAccessToken(fallbackToken: String?): String?
    fun accessTokenExpiresAtMs(): Long
    fun isSessionAlive(): Boolean
    suspend fun refreshAccessToken(failedToken: String?): String?
}

internal fun WebSocketSocketHandle.closeQuietly(code: Int, reason: String?) {
    try {
        close(code, reason)
    } catch (_: Throwable) {
    }
}

internal fun WebSocketSocketHandle.cancelQuietly() {
    try {
        cancel()
    } catch (_: Throwable) {
    }
}

internal fun WebSocketSocketHandle.sendQuietly(text: String) {
    try {
        send(text)
    } catch (_: Throwable) {
    }
}
