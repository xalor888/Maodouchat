package com.maodouchat.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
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
    private val lock = Any()
    private var refreshJob: Job? = null
    private var activeGeneration = 0L
    private var nextRetryDelayMs = INITIAL_RETRY_DELAY_MS

    fun refreshThenReconnect() {
        if (!shouldReconnect()) return
        val targetScope = scope()
        val (previousJob, nextJob) = synchronized(lock) {
            val previous = refreshJob
            activeGeneration += 1L
            val myGeneration = activeGeneration
            val launched = targetScope.launch(start = CoroutineStart.LAZY) {
                runRefresh(myGeneration)
            }
            refreshJob = launched
            previous to launched
        }
        previousJob?.cancel()
        nextJob.start()
    }

    fun cancel() {
        val jobToCancel = synchronized(lock) {
            activeGeneration += 1L
            val current = refreshJob
            refreshJob = null
            nextRetryDelayMs = INITIAL_RETRY_DELAY_MS
            current
        }
        jobToCancel?.cancel()
    }

    fun resetBackoff() {
        synchronized(lock) {
            nextRetryDelayMs = INITIAL_RETRY_DELAY_MS
        }
    }

    private suspend fun runRefresh(myGeneration: Long) {
        val failedToken = currentAccessToken()
        val refreshed = try {
            refreshAccessToken(failedToken)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            null
        }
        currentCoroutineContext().ensureActive()
        if (!shouldReconnect()) {
            clearIfActive(myGeneration)
            return
        }
        if (!refreshed.isNullOrBlank()) {
            val accepted = synchronized(lock) {
                if (myGeneration != activeGeneration) {
                    false
                } else {
                    refreshJob = null
                    nextRetryDelayMs = INITIAL_RETRY_DELAY_MS
                    true
                }
            }
            if (accepted) onRefreshedToken(refreshed)
        } else if (isSessionAlive()) {
            val retryDelayMs = synchronized(lock) {
                if (myGeneration != activeGeneration) {
                    null
                } else {
                    refreshJob = null
                    val delayMs = nextRetryDelayMs
                    nextRetryDelayMs = (nextRetryDelayMs * 2).coerceAtMost(MAX_RETRY_DELAY_MS)
                    delayMs
                }
            }
            if (retryDelayMs != null) onRefreshFailureRetry(retryDelayMs)
        } else {
            if (clearIfActive(myGeneration)) onSessionDead()
        }
    }

    private fun clearIfActive(myGeneration: Long): Boolean = synchronized(lock) {
        if (myGeneration != activeGeneration) {
            false
        } else {
            refreshJob = null
            true
        }
    }

    private companion object {
        const val INITIAL_RETRY_DELAY_MS = 1_000L
        const val MAX_RETRY_DELAY_MS = 30_000L
    }
}
