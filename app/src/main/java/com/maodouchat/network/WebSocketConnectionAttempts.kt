package com.maodouchat.network

import com.maodouchat.core.realtime.WebSocketSessionGate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob

internal enum class AttemptPhase {
    CONNECTING,
    WATCHDOG_TIMED_OUT,
    CONNECTED,
    TERMINATED,
}

internal class WebSocketAttempt(
    val session: Long,
    val ownerGeneration: Long,
    val endpoint: WebSocketEndpoint,
) {
    var handle: WebSocketSocketHandle? = null
    var phase: AttemptPhase = AttemptPhase.CONNECTING
}

internal sealed interface SocketAttachDisposition {
    data object Keep : SocketAttachDisposition
    data object CloseSuperseded : SocketAttachDisposition
    data object CancelWatchdog : SocketAttachDisposition
}

internal data class DisconnectStateSnapshot(
    val parentToCancel: Job,
    val socketToClose: WebSocketSocketHandle?,
)

internal sealed interface ConnectTransition {
    data object Rejected : ConnectTransition
    data class Reused(val generation: Long?) : ConnectTransition
    data class Started(
        val attempt: WebSocketAttempt,
        val scope: CoroutineScope,
        val parametersChanged: Boolean,
        val replacedParent: Job?,
        val previousSocketToClose: WebSocketSocketHandle?,
    ) : ConnectTransition
}

internal class WebSocketConnectionAttempts(
    private val dispatcher: CoroutineDispatcher,
) {
    private val sessionGate = WebSocketSessionGate()
    private var connectionParent: Job = SupervisorJob()
    private var endpoint: WebSocketEndpoint? = null
    private var activeAttempt: WebSocketAttempt? = null
    private var connectionGeneration: Long = 0L
    private var shouldReconnect: Boolean = false

    fun shouldReconnectFlag(): Boolean = shouldReconnect

    fun currentEndpoint(): WebSocketEndpoint? = endpoint

    fun currentScope(): CoroutineScope = CoroutineScope(connectionParent + dispatcher)

    fun isCurrentSession(session: Long): Boolean = sessionGate.isCurrent(session)

    fun isAttemptCurrent(attempt: WebSocketAttempt): Boolean =
        activeAttempt === attempt &&
            attempt.phase != AttemptPhase.TERMINATED &&
            sessionGate.isCurrent(attempt.session)

    fun isAttemptConnected(attempt: WebSocketAttempt): Boolean =
        isAttemptCurrent(attempt) && attempt.phase == AttemptPhase.CONNECTED

    fun isConnected(): Boolean =
        activeAttempt?.let(::isAttemptConnected) == true

    fun connectedHandle(): WebSocketSocketHandle? =
        activeAttempt?.takeIf(::isAttemptConnected)?.handle

    fun connectedHandleIfCurrent(attempt: WebSocketAttempt): WebSocketSocketHandle? =
        attempt.takeIf(::isAttemptConnected)?.handle

    fun canAcceptMessage(attempt: WebSocketAttempt): Boolean = isAttemptCurrent(attempt)

    fun isReconnectAllowed(expectedSession: Long): Boolean =
        shouldReconnect && sessionGate.isCurrent(expectedSession)

    fun beginConnect(
        newServerUrl: String,
        newToken: String,
        isReconnect: Boolean,
        reconnectSession: Long?,
    ): ConnectTransition {
        if (isReconnect && !shouldReconnect) return ConnectTransition.Rejected
        if (isReconnect && reconnectSession != null && !sessionGate.isCurrent(reconnectSession)) {
            return ConnectTransition.Rejected
        }
        if (newToken.isBlank()) return ConnectTransition.Rejected

        val newEndpoint = WebSocketEndpoint(newServerUrl, newToken)
        val parametersChanged = endpoint != newEndpoint
        val current = activeAttempt
        val currentActive = current != null && current.phase != AttemptPhase.TERMINATED
        if (!parametersChanged && currentActive) {
            return ConnectTransition.Reused(current.ownerGeneration.takeIf { it > 0L })
        }

        val replacedParent = ensureActiveParent()
        val previousSocketToClose = if (parametersChanged && current != null) {
            current.phase = AttemptPhase.TERMINATED
            current.handle
        } else {
            null
        }

        val session = sessionGate.nextSession()
        if (!isReconnect) {
            connectionGeneration += 1L
        }
        val attempt = WebSocketAttempt(
            session = session,
            ownerGeneration = connectionGeneration,
            endpoint = newEndpoint,
        )
        activeAttempt = attempt
        endpoint = newEndpoint
        shouldReconnect = true
        return ConnectTransition.Started(
            attempt = attempt,
            scope = currentScope(),
            parametersChanged = parametersChanged,
            replacedParent = replacedParent,
            previousSocketToClose = previousSocketToClose,
        )
    }

    fun attachSocketHandle(
        attempt: WebSocketAttempt,
        createdHandle: WebSocketSocketHandle,
    ): SocketAttachDisposition {
        val stillCurrent = activeAttempt === attempt &&
            sessionGate.isCurrent(attempt.session) &&
            shouldReconnect
        return when {
            !stillCurrent -> SocketAttachDisposition.CloseSuperseded
            attempt.phase == AttemptPhase.TERMINATED -> SocketAttachDisposition.Keep
            attempt.phase == AttemptPhase.WATCHDOG_TIMED_OUT -> {
                attempt.handle = createdHandle
                SocketAttachDisposition.CancelWatchdog
            }
            else -> {
                if (attempt.handle == null) attempt.handle = createdHandle
                SocketAttachDisposition.Keep
            }
        }
    }

    fun markOpen(attempt: WebSocketAttempt, socket: WebSocketSocketHandle): Boolean {
        if (!isAttemptCurrent(attempt) || !shouldReconnect) return false
        if (attempt.handle == null) attempt.handle = socket
        attempt.phase = AttemptPhase.CONNECTED
        return true
    }

    fun markWatchdogTimeout(attempt: WebSocketAttempt): Boolean {
        val stillWaiting = isAttemptCurrent(attempt) &&
            attempt.phase == AttemptPhase.CONNECTING &&
            shouldReconnect
        if (!stillWaiting) return false
        attempt.phase = AttemptPhase.WATCHDOG_TIMED_OUT
        return true
    }

    fun markTerminated(attempt: WebSocketAttempt): Boolean {
        if (!isAttemptCurrent(attempt)) return false
        attempt.phase = AttemptPhase.TERMINATED
        return true
    }

    fun stopReconnecting() {
        shouldReconnect = false
    }

    fun stopReconnectingIfCurrent(expectedSession: Long) {
        if (sessionGate.isCurrent(expectedSession)) {
            shouldReconnect = false
        }
    }

    fun updateEndpointToken(refreshedToken: String): WebSocketEndpoint? {
        val currentEndpoint = endpoint ?: return null
        val updated = currentEndpoint.copy(accessToken = refreshedToken)
        endpoint = updated
        return updated
    }

    fun resetForDisconnect(): DisconnectStateSnapshot {
        shouldReconnect = false
        sessionGate.invalidate()
        val parentToCancel = connectionParent
        connectionParent = SupervisorJob()
        endpoint = null
        val previousAttempt = activeAttempt
        val socketToClose = previousAttempt?.handle
        previousAttempt?.phase = AttemptPhase.TERMINATED
        activeAttempt = null
        return DisconnectStateSnapshot(
            parentToCancel = parentToCancel,
            socketToClose = socketToClose,
        )
    }

    private fun ensureActiveParent(): Job? {
        if (connectionParent.isActive) return null
        val oldParent = connectionParent
        connectionParent = SupervisorJob()
        return oldParent
    }
}
