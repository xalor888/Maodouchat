package com.maodouchat.network

import com.maodouchat.core.model.WebSocketErrorKind
import com.maodouchat.core.model.WebSocketEvent
import kotlinx.coroutines.Job
import kotlinx.serialization.json.Json

internal class WebSocketSocketEventHandler(
    private val stateLock: Any,
    private val attempts: WebSocketConnectionAttempts,
    private val timers: WebSocketConnectionTimers,
    private val reconnectCoordinator: WebSocketReconnectCoordinator,
    private val json: Json,
    private val onEvent: (generation: Long, event: WebSocketEvent) -> Unit,
    private val onError: (generation: Long, kind: WebSocketErrorKind, cause: Throwable) -> Unit,
) {
    fun createCallbacks(attempt: WebSocketAttempt): WebSocketSocketCallbacks =
        object : WebSocketSocketCallbacks {
            override fun onOpen(socket: WebSocketSocketHandle) {
                handleOpen(attempt, socket)
            }

            override fun onMessage(text: String) {
                handleMessage(attempt, text)
            }

            override fun onClosing(socket: WebSocketSocketHandle, code: Int, reason: String) {
                handleClosing(attempt, socket, code, reason)
            }

            override fun onFailure(error: Throwable, httpCode: Int?, retryAfterHeader: String?) {
                handleFailure(attempt, error, httpCode, retryAfterHeader)
            }
        }

    fun handleConnectException(attempt: WebSocketAttempt, error: Exception) {
        val termination = terminateAttempt(attempt) { shouldReconnect ->
            WebSocketRecoveryPolicy.onConnectException(error, shouldReconnect)
        } ?: return
        termination.jobsToCancel.forEach(Job::cancel)
        onError(attempt.ownerGeneration, WebSocketErrorKind.CONNECTION, error)
        reconnectCoordinator.executeRecoveryAction(attempt.session, termination.action)
    }

    private fun handleOpen(attempt: WebSocketAttempt, socket: WebSocketSocketHandle) {
        val openPlan = synchronized(stateLock) {
            if (!attempts.markOpen(attempt, socket)) return@synchronized null
            timers.markTrafficNow()
            val jobsToCancel = reconnectCoordinator.onAttemptOpenedLocked()
            jobsToCancel += timers.cancelAllLocked()
            val (heartbeat, stability) = timers.scheduleConnectedTimersLocked(attempts.currentScope(), attempt)
            OpenPlan(jobsToCancel, heartbeat, stability)
        } ?: run {
            socket.closeQuietly(WebSocketTransportDefaults.CLOSE_NORMAL, "superseded")
            return
        }

        openPlan.jobsToCancel.forEach(Job::cancel)
        reconnectCoordinator.resetRefreshBackoff()
        openPlan.heartbeat.start()
        openPlan.stability.start()
        onEvent(attempt.ownerGeneration, WebSocketEvent.Connected(true))
    }

    private fun handleMessage(attempt: WebSocketAttempt, text: String) {
        val accepted = synchronized(stateLock) {
            attempts.canAcceptMessage(attempt)
        }
        if (!accepted) return
        timers.markTrafficNow()
        when (val result = WebSocketMessageDecoder.decodeEnvelope(text, json)) {
            is WebSocketDecodeResult.Event -> onEvent(attempt.ownerGeneration, result.event)
            is WebSocketDecodeResult.Error -> onError(attempt.ownerGeneration, result.kind, result.cause)
            null -> Unit
        }
    }

    private fun handleClosing(
        attempt: WebSocketAttempt,
        socket: WebSocketSocketHandle,
        code: Int,
        reason: String,
    ) {
        socket.closeQuietly(WebSocketTransportDefaults.CLOSE_NORMAL, null)
        val termination = terminateAttempt(attempt) { shouldReconnect ->
            WebSocketRecoveryPolicy.onClosing(code, reason, shouldReconnect)
        } ?: return
        termination.jobsToCancel.forEach(Job::cancel)
        onEvent(attempt.ownerGeneration, WebSocketEvent.Disconnected)
        reconnectCoordinator.executeRecoveryAction(attempt.session, termination.action)
    }

    private fun handleFailure(
        attempt: WebSocketAttempt,
        error: Throwable,
        httpCode: Int?,
        retryAfterHeader: String?,
    ) {
        val termination = terminateAttempt(attempt) { shouldReconnect ->
            WebSocketRecoveryPolicy.onFailure(error, httpCode, retryAfterHeader, shouldReconnect)
        } ?: return
        termination.jobsToCancel.forEach(Job::cancel)
        onError(attempt.ownerGeneration, WebSocketErrorKind.CONNECTION, error)
        onEvent(attempt.ownerGeneration, WebSocketEvent.Disconnected)
        reconnectCoordinator.executeRecoveryAction(attempt.session, termination.action)
    }

    private fun terminateAttempt(
        attempt: WebSocketAttempt,
        decideAction: (shouldReconnect: Boolean) -> WebSocketRecoveryAction,
    ): TerminationPlan? = synchronized(stateLock) {
        if (!attempts.markTerminated(attempt)) return@synchronized null
        val jobsToCancel = timers.cancelAllLocked()
        val action = decideAction(attempts.shouldReconnectFlag())
        if (action == WebSocketRecoveryAction.StopAsAuthDead ||
            action == WebSocketRecoveryAction.StopAsNonRecoverable
        ) {
            attempts.stopReconnecting()
        }
        jobsToCancel += reconnectCoordinator.prepareForTerminationLocked(attempt.session, action)
        TerminationPlan(jobsToCancel, action)
    }

    private data class OpenPlan(
        val jobsToCancel: List<Job>,
        val heartbeat: Job,
        val stability: Job,
    )

    private data class TerminationPlan(
        val jobsToCancel: List<Job>,
        val action: WebSocketRecoveryAction,
    )
}
