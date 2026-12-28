package com.maodouchat.network

import com.maodouchat.core.model.WsMessage
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

internal class WebSocketConnectionTimers(
    private val stateLock: Any,
    private val attempts: WebSocketConnectionAttempts,
    private val onStableConnection: () -> Unit,
    private val json: Json,
    private val clockMs: () -> Long,
    private val logWarning: (message: String, cause: Throwable?) -> Unit,
) {
    private val lastTrafficAtMs = AtomicLong(0L)
    private var heartbeatJob: Job? = null
    private var connectWatchdogJob: Job? = null
    private var stabilityResetJob: Job? = null

    fun markTrafficNow() {
        lastTrafficAtMs.set(clockMs())
    }

    fun resetTraffic() {
        lastTrafficAtMs.set(0L)
    }

    fun scheduleConnectWatchdogLocked(
        scope: CoroutineScope,
        attempt: WebSocketAttempt,
    ): Job {
        val watchdog = scope.launch(start = CoroutineStart.LAZY) {
            runConnectWatchdog(attempt)
        }
        connectWatchdogJob = watchdog
        return watchdog
    }

    fun scheduleConnectedTimersLocked(
        scope: CoroutineScope,
        attempt: WebSocketAttempt,
    ): Pair<Job, Job> {
        val heartbeat = scope.launch(start = CoroutineStart.LAZY) {
            runHeartbeat(attempt)
        }
        val stability = scope.launch(start = CoroutineStart.LAZY) {
            runStabilityReset(attempt)
        }
        heartbeatJob = heartbeat
        stabilityResetJob = stability
        return heartbeat to stability
    }

    fun cancelAllLocked(): MutableList<Job> {
        val jobs = mutableListOf<Job>()
        heartbeatJob?.let(jobs::add)
        heartbeatJob = null
        connectWatchdogJob?.let(jobs::add)
        connectWatchdogJob = null
        stabilityResetJob?.let(jobs::add)
        stabilityResetJob = null
        return jobs
    }

    fun clearRefsLocked() {
        heartbeatJob = null
        connectWatchdogJob = null
        stabilityResetJob = null
    }

    private suspend fun runConnectWatchdog(attempt: WebSocketAttempt) {
        delay(WebSocketTransportDefaults.CONNECT_WATCHDOG_MS)
        val socketToCancel = synchronized(stateLock) {
            if (!attempts.markWatchdogTimeout(attempt)) return@synchronized null
            attempt.handle
        } ?: return
        logWarning(
            "connect watchdog: not open after ${WebSocketTransportDefaults.CONNECT_WATCHDOG_MS}ms, cancelling attempt",
            null,
        )
        socketToCancel.cancelQuietly()
    }

    private suspend fun runHeartbeat(attempt: WebSocketAttempt) {
        while (true) {
            delay(WebSocketTransportDefaults.HEARTBEAT_INTERVAL_MS)
            val handle = synchronized(stateLock) {
                attempts.connectedHandleIfCurrent(attempt)
            } ?: return
            val now = clockMs()
            val staleFor = now - lastTrafficAtMs.get()
            if (staleFor >= WebSocketTransportDefaults.HEARTBEAT_DEAD_AFTER_MS) {
                logWarning("heartbeat: no traffic for ${staleFor}ms, closing stale connection", null)
                handle.cancelQuietly()
                return
            }
            val ping = json.encodeToString(WsMessage.serializer(), WsMessage("PING", now.toString()))
            handle.sendQuietly(ping)
        }
    }

    private suspend fun runStabilityReset(attempt: WebSocketAttempt) {
        delay(WebSocketTransportDefaults.STABLE_CONNECTION_RESET_MS)
        synchronized(stateLock) {
            if (attempts.isAttemptConnected(attempt)) {
                onStableConnection()
            }
        }
    }
}
