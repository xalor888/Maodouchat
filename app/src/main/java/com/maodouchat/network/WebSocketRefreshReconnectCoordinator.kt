package com.maodouchat.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

internal sealed interface WebSocketRefreshOutcome {
    data class Refreshed(val accessToken: String) : WebSocketRefreshOutcome
    data class Retry(val delayMs: Long) : WebSocketRefreshOutcome
    data object SessionDead : WebSocketRefreshOutcome
}

internal sealed interface WebSocketReconnectTokenResult {
    data class UseToken(val accessToken: String) : WebSocketReconnectTokenResult
    data object SessionDead : WebSocketReconnectTokenResult
}

internal suspend fun fetchRefreshedToken(
    failedToken: String?,
    refreshAccessToken: suspend (String?) -> String?,
): String? = try {
    refreshAccessToken(failedToken)
} catch (cancellation: CancellationException) {
    throw cancellation
} catch (_: Exception) {
    null
}

internal class WebSocketReconnectTokenResolver(
    private val tokenSource: WebSocketTokenSource,
    private val clockMs: () -> Long,
) {
    suspend fun resolve(fallbackToken: String?): WebSocketReconnectTokenResult {
        val hasManagedSession = tokenSource.hasManagedSession()
        val currentToken = if (hasManagedSession) {
            tokenSource.currentAccessToken(fallbackToken)?.takeIf(String::isNotBlank)
        } else {
            fallbackToken?.takeIf(String::isNotBlank)
        } ?: return WebSocketReconnectTokenResult.SessionDead

        if (!hasManagedSession) return WebSocketReconnectTokenResult.UseToken(currentToken)
        val expiresAt = tokenSource.accessTokenExpiresAtMs()
        val stale = expiresAt > 0L &&
            expiresAt <= clockMs() + WebSocketTransportDefaults.ACCESS_TOKEN_REFRESH_LEEWAY_MS
        if (!stale) return WebSocketReconnectTokenResult.UseToken(currentToken)

        val refreshed = fetchRefreshedToken(currentToken, tokenSource::refreshAccessToken)
        return when {
            !refreshed.isNullOrBlank() -> WebSocketReconnectTokenResult.UseToken(refreshed)
            tokenSource.isSessionAlive() -> WebSocketReconnectTokenResult.UseToken(currentToken)
            else -> WebSocketReconnectTokenResult.SessionDead
        }
    }
}

/**
 * Owns the WebSocket token-refresh and reconnect chain.
 *
 * WebSocket callbacks arrive on OkHttp threads, so the chain runs in the transport scope.
 */
internal class WebSocketRefreshReconnectCoordinator(
    private val scope: () -> CoroutineScope,
    private val shouldReconnect: () -> Boolean,
    private val currentAccessToken: () -> String? = { null },
    private val refreshAccessToken: suspend (String?) -> String?,
    private val isSessionAlive: () -> Boolean,
    private val onRefreshedToken: (String) -> Unit = {},
    private val onRefreshFailureRetry: (Long) -> Unit = {},
    private val onSessionDead: () -> Unit = {},
) {
    private val lock = Any()
    private var refreshJob: Job? = null
    private var activeGeneration = 0L
    private var nextRetryDelayMs = INITIAL_RETRY_DELAY_MS

    fun refreshThenReconnect() {
        if (!shouldReconnect()) return
        val targetScope = scope()
        val failedToken = currentAccessToken()
        val (previousJob, nextJob) = prepareRefresh(targetScope, failedToken, ::dispatchStandaloneOutcome)
        previousJob?.cancel()
        nextJob.start()
    }

    fun prepareRefresh(
        targetScope: CoroutineScope,
        failedToken: String?,
        onOutcome: (WebSocketRefreshOutcome) -> Unit,
    ): Pair<Job?, Job> = synchronized(lock) {
        val previous = refreshJob
        activeGeneration += 1L
        val myGeneration = activeGeneration
        val launched = targetScope.launch(start = CoroutineStart.LAZY) {
            runRefresh(myGeneration, failedToken, onOutcome)
        }
        refreshJob = launched
        previous to launched
    }

    fun detachForCancel(): Job? = synchronized(lock) {
        activeGeneration += 1L
        val current = refreshJob
        refreshJob = null
        nextRetryDelayMs = INITIAL_RETRY_DELAY_MS
        current
    }

    fun cancel() {
        detachForCancel()?.cancel()
    }

    fun resetBackoff() {
        synchronized(lock) {
            nextRetryDelayMs = INITIAL_RETRY_DELAY_MS
        }
    }

    private fun dispatchStandaloneOutcome(outcome: WebSocketRefreshOutcome) {
        when (outcome) {
            is WebSocketRefreshOutcome.Refreshed -> onRefreshedToken(outcome.accessToken)
            is WebSocketRefreshOutcome.Retry -> onRefreshFailureRetry(outcome.delayMs)
            WebSocketRefreshOutcome.SessionDead -> onSessionDead()
        }
    }

    private suspend fun runRefresh(
        myGeneration: Long,
        failedToken: String?,
        onOutcome: (WebSocketRefreshOutcome) -> Unit,
    ) {
        val refreshed = fetchRefreshedToken(failedToken, refreshAccessToken)
        currentCoroutineContext().ensureActive()
        if (!shouldReconnect()) {
            clearIfActive(myGeneration)
            return
        }
        val outcome = if (!refreshed.isNullOrBlank()) {
            completeRefreshed(myGeneration, refreshed)
        } else if (isSessionAlive()) {
            completeRetry(myGeneration)
        } else {
            if (clearIfActive(myGeneration)) WebSocketRefreshOutcome.SessionDead else null
        }
        if (outcome != null) onOutcome(outcome)
    }

    private fun completeRefreshed(myGeneration: Long, refreshed: String): WebSocketRefreshOutcome? =
        synchronized(lock) {
            if (myGeneration != activeGeneration) {
                null
            } else {
                refreshJob = null
                nextRetryDelayMs = INITIAL_RETRY_DELAY_MS
                WebSocketRefreshOutcome.Refreshed(refreshed)
            }
        }

    private fun completeRetry(myGeneration: Long): WebSocketRefreshOutcome? =
        synchronized(lock) {
            if (myGeneration != activeGeneration) {
                null
            } else {
                refreshJob = null
                val delayMs = nextRetryDelayMs
                nextRetryDelayMs = (nextRetryDelayMs * 2).coerceAtMost(MAX_RETRY_DELAY_MS)
                WebSocketRefreshOutcome.Retry(delayMs)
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
