package com.maodouchat.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * Owns the WebSocket token-refresh and reconnect chain.
 *
 * WebSocket callbacks arrive on OkHttp threads, so the chain runs in the transport scope.
 */
internal class WebSocketRefreshReconnectCoordinator(
    private val scope: () -> CoroutineScope,
    private val shouldReconnect: () -> Boolean,
    private val currentAccessToken: () -> String?,
    private val refreshAccessToken: suspend (String?) -> String?,
    private val isSessionAlive: () -> Boolean,
    private val onRefreshedToken: (String) -> Unit,
    private val onRefreshFailureRetry: (Long) -> Unit,
    private val onSessionDead: () -> Unit,
) {
    private var refreshJob: Job? = null
    private var nextRetryDelayMs = INITIAL_RETRY_DELAY_MS

    @Synchronized
    fun refreshThenReconnect() {
        if (!shouldReconnect()) return
        refreshJob?.cancel()
        refreshJob = scope().launch {
            val failedToken = currentAccessToken()
            val refreshed = try {
                refreshAccessToken(failedToken)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                null
            }
            currentCoroutineContext().ensureActive()
            if (!shouldReconnect()) return@launch
            if (!refreshed.isNullOrBlank()) {
                nextRetryDelayMs = INITIAL_RETRY_DELAY_MS
                onRefreshedToken(refreshed)
            } else if (isSessionAlive()) {
                val retryDelayMs = nextRetryDelayMs
                nextRetryDelayMs = (nextRetryDelayMs * 2).coerceAtMost(MAX_RETRY_DELAY_MS)
                onRefreshFailureRetry(retryDelayMs)
            } else {
                onSessionDead()
            }
        }
    }

    @Synchronized
    fun cancel() {
        refreshJob?.cancel()
        refreshJob = null
        nextRetryDelayMs = INITIAL_RETRY_DELAY_MS
    }

    @Synchronized
    fun resetBackoff() {
        nextRetryDelayMs = INITIAL_RETRY_DELAY_MS
    }

    private companion object {
        const val INITIAL_RETRY_DELAY_MS = 1_000L
        const val MAX_RETRY_DELAY_MS = 30_000L
    }
}
