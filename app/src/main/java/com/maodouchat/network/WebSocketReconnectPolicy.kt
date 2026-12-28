package com.maodouchat.network

import com.maodouchat.core.model.isNonRecoverableWebSocketNetworkError
import com.maodouchat.core.realtime.WebSocketCloseReasonPolicy

internal object WebSocketTransportDefaults {
    const val INITIAL_RECONNECT_DELAY_MS = 1_000L
    const val MAX_RECONNECT_DELAY_MS = 30_000L
    const val MAX_FAST_RECONNECT_ATTEMPTS = 20
    const val RECONNECT_SLOW_INTERVAL_MS = 60_000L
    const val CONNECTION_LIMIT_BACKOFF_MS = 8_000L
    const val HEARTBEAT_INTERVAL_MS = 20_000L
    const val HEARTBEAT_DEAD_AFTER_MS = 30_000L
    const val CONNECT_WATCHDOG_MS = 8_000L
    const val STABLE_CONNECTION_RESET_MS = 30_000L
    const val ACCESS_TOKEN_REFRESH_LEEWAY_MS = 60_000L
    const val DEFAULT_RETRY_AFTER_SECONDS = 30L
    const val MIN_RETRY_AFTER_SECONDS = 1L
    const val MAX_RETRY_AFTER_SECONDS = 60L
    const val CLOSE_NORMAL = 1000
    const val CLOSE_POLICY_VIOLATION = 1008
    const val HTTP_UNAUTHORIZED = 401
    const val HTTP_FORBIDDEN = 403
    const val HTTP_TOO_MANY_REQUESTS = 429
    const val CONNECTION_LIMIT_REASON = "连接数超限"
}

internal sealed interface WebSocketRecoveryAction {
    data object RefreshToken : WebSocketRecoveryAction
    data object StopAsAuthDead : WebSocketRecoveryAction
    data object StopAsNonRecoverable : WebSocketRecoveryAction
    data class ScheduleReconnectWithDelay(val baseDelayMs: Long) : WebSocketRecoveryAction
    data object ScheduleReconnect : WebSocketRecoveryAction
    data object Ignore : WebSocketRecoveryAction
}

internal object WebSocketRecoveryPolicy {
    fun onClosing(
        code: Int,
        reason: String,
        shouldReconnect: Boolean,
    ): WebSocketRecoveryAction = when {
        code == WebSocketTransportDefaults.CLOSE_POLICY_VIOLATION &&
            WebSocketCloseReasonPolicy.isRecoverableExpiryReason(reason) &&
            shouldReconnect -> WebSocketRecoveryAction.RefreshToken

        code == WebSocketTransportDefaults.CLOSE_POLICY_VIOLATION &&
            WebSocketCloseReasonPolicy.isAuthDeathReason(reason) -> WebSocketRecoveryAction.StopAsAuthDead

        code == WebSocketTransportDefaults.CLOSE_POLICY_VIOLATION &&
            reason.isBlank() &&
            shouldReconnect -> WebSocketRecoveryAction.RefreshToken

        code == WebSocketTransportDefaults.CLOSE_POLICY_VIOLATION &&
            reason.contains(WebSocketTransportDefaults.CONNECTION_LIMIT_REASON) &&
            shouldReconnect -> WebSocketRecoveryAction.ScheduleReconnectWithDelay(
            WebSocketTransportDefaults.CONNECTION_LIMIT_BACKOFF_MS,
        )

        shouldReconnect -> WebSocketRecoveryAction.ScheduleReconnect
        else -> WebSocketRecoveryAction.Ignore
    }

    fun onFailure(
        error: Throwable,
        httpCode: Int?,
        retryAfterHeader: String?,
        shouldReconnect: Boolean,
    ): WebSocketRecoveryAction {
        if (httpCode == WebSocketTransportDefaults.HTTP_UNAUTHORIZED ||
            httpCode == WebSocketTransportDefaults.HTTP_FORBIDDEN
        ) {
            return if (shouldReconnect) WebSocketRecoveryAction.RefreshToken else WebSocketRecoveryAction.Ignore
        }
        if (httpCode == WebSocketTransportDefaults.HTTP_TOO_MANY_REQUESTS) {
            return if (shouldReconnect) {
                WebSocketRecoveryAction.ScheduleReconnectWithDelay(parseRetryAfterMs(retryAfterHeader))
            } else {
                WebSocketRecoveryAction.Ignore
            }
        }
        return onConnectException(error, shouldReconnect)
    }

    fun onConnectException(
        error: Throwable,
        shouldReconnect: Boolean,
    ): WebSocketRecoveryAction = when {
        isNonRecoverableWebSocketNetworkError(error) -> WebSocketRecoveryAction.StopAsNonRecoverable
        shouldReconnect -> WebSocketRecoveryAction.ScheduleReconnect
        else -> WebSocketRecoveryAction.Ignore
    }

    fun parseRetryAfterMs(retryAfterHeader: String?): Long =
        (retryAfterHeader?.toLongOrNull() ?: WebSocketTransportDefaults.DEFAULT_RETRY_AFTER_SECONDS)
            .coerceIn(
                WebSocketTransportDefaults.MIN_RETRY_AFTER_SECONDS,
                WebSocketTransportDefaults.MAX_RETRY_AFTER_SECONDS,
            ) * 1_000L
}

internal class WebSocketBackoffState(
    private val jitterSource: () -> Double = Math::random,
) {
    private var attempts: Int = 0
    private var nextDelayMs: Long = WebSocketTransportDefaults.INITIAL_RECONNECT_DELAY_MS

    fun nextExponentialDelayMs(): Long {
        attempts += 1
        val baseDelay = if (attempts > WebSocketTransportDefaults.MAX_FAST_RECONNECT_ATTEMPTS) {
            WebSocketTransportDefaults.RECONNECT_SLOW_INTERVAL_MS
        } else {
            val currentDelay = nextDelayMs
            nextDelayMs = (currentDelay * 2).coerceAtMost(WebSocketTransportDefaults.MAX_RECONNECT_DELAY_MS)
            currentDelay
        }
        return applyJitter(baseDelay)
    }

    fun nextFixedDelayMs(baseDelayMs: Long): Long {
        attempts += 1
        val baseDelay = if (attempts > WebSocketTransportDefaults.MAX_FAST_RECONNECT_ATTEMPTS) {
            WebSocketTransportDefaults.RECONNECT_SLOW_INTERVAL_MS
        } else {
            baseDelayMs.coerceAtMost(WebSocketTransportDefaults.MAX_RECONNECT_DELAY_MS)
        }
        return applyJitter(baseDelay)
    }

    fun resetAll() {
        attempts = 0
        nextDelayMs = WebSocketTransportDefaults.INITIAL_RECONNECT_DELAY_MS
    }

    fun resetDelayOnly() {
        nextDelayMs = WebSocketTransportDefaults.INITIAL_RECONNECT_DELAY_MS
    }

    fun resetAttemptsOnly() {
        attempts = 0
    }

    private fun applyJitter(baseDelay: Long): Long {
        val jitter = (baseDelay * 0.2 * (jitterSource() - 0.5) * 2).toLong()
        return (baseDelay + jitter).coerceAtLeast(0L)
    }
}
