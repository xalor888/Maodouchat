package com.maodouchat.network

import com.maodouchat.core.model.TypingPayload
import com.maodouchat.core.model.WebSocketErrorKind
import com.maodouchat.core.model.WebSocketEvent
import com.maodouchat.core.model.WsMessage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.serialization.json.Json

internal class WebSocketConnectionLifecycle(
    private val socketFactory: (url: String, token: String, callbacks: WebSocketSocketCallbacks) -> WebSocketSocketHandle,
    tokenSource: WebSocketTokenSource,
    onEvent: (generation: Long, event: WebSocketEvent) -> Unit,
    onError: (generation: Long, kind: WebSocketErrorKind, cause: Throwable) -> Unit,
    onAuthDeath: () -> Unit,
    logWarning: (message: String, cause: Throwable?) -> Unit = { _, _ -> },
    private val json: Json = webSocketTransportJson,
    clockMs: () -> Long = System::currentTimeMillis,
    jitterSource: () -> Double = Math::random,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val stateLock = Any()
    private val attempts = WebSocketConnectionAttempts(dispatcher)
    private val reconnectCoordinator = WebSocketReconnectCoordinator(
        stateLock = stateLock,
        attempts = attempts,
        tokenSource = tokenSource,
        clockMs = clockMs,
        jitterSource = jitterSource,
        onReconnectWithToken = { url, token, failedSession ->
            connectInternal(url, token, isReconnect = true, reconnectSession = failedSession)
        },
        onAuthDeath = onAuthDeath,
    )
    private val timers = WebSocketConnectionTimers(
        stateLock = stateLock,
        attempts = attempts,
        onStableConnection = reconnectCoordinator::onAttemptStableLocked,
        json = json,
        clockMs = clockMs,
        logWarning = logWarning,
    )
    private val eventHandler = WebSocketSocketEventHandler(
        stateLock = stateLock,
        attempts = attempts,
        timers = timers,
        reconnectCoordinator = reconnectCoordinator,
        json = json,
        onEvent = onEvent,
        onError = onError,
    )

    fun open(serverUrl: String, accessToken: String, reconnect: Boolean): Long? =
        connectInternal(serverUrl, accessToken, isReconnect = reconnect, reconnectSession = null)

    fun connect(
        serverUrl: String,
        accessToken: String,
        isReconnect: Boolean = false,
        reconnectSession: Long? = null,
    ): Boolean = connectInternal(serverUrl, accessToken, isReconnect, reconnectSession) != null

    fun disconnect() {
        val snapshot: DisconnectStateSnapshot
        val refreshJobToCancel: Job?
        synchronized(stateLock) {
            snapshot = attempts.resetForDisconnect()
            refreshJobToCancel = reconnectCoordinator.resetForDisconnectLocked()
            timers.clearRefsLocked()
            timers.resetTraffic()
        }
        refreshJobToCancel?.cancel()
        snapshot.parentToCancel.cancel()
        snapshot.socketToClose?.closeQuietly(WebSocketTransportDefaults.CLOSE_NORMAL, "signed out")
    }

    fun isConnected(): Boolean = synchronized(stateLock) { attempts.isConnected() }

    fun sendRaw(text: String): Boolean {
        val handle = connectedHandle() ?: return false
        return handle.send(text)
    }

    fun sendTyping(chatId: String, isTyping: Boolean): Boolean {
        val payload = json.encodeToString(TypingPayload.serializer(), TypingPayload("", chatId, isTyping))
        return sendMessage(WsMessage("TYPING", payload))
    }

    fun sendPresence(foreground: Boolean): Boolean =
        sendMessage(WsMessage(type = "PRESENCE", payload = if (foreground) "true" else "false"))

    private fun sendMessage(message: WsMessage): Boolean {
        val handle = connectedHandle() ?: return false
        return handle.send(json.encodeToString(WsMessage.serializer(), message))
    }

    private fun connectedHandle(): WebSocketSocketHandle? =
        synchronized(stateLock) { attempts.connectedHandle() }

    private fun connectInternal(
        newServerUrl: String,
        newToken: String,
        isReconnect: Boolean,
        reconnectSession: Long?,
    ): Long? {
        val plan = synchronized(stateLock) {
            when (val transition = attempts.beginConnect(newServerUrl, newToken, isReconnect, reconnectSession)) {
                ConnectTransition.Rejected -> ConnectPlan.Rejected
                is ConnectTransition.Reused -> ConnectPlan.Reused(transition.generation)
                is ConnectTransition.Started -> {
                    val jobsToCancel = reconnectCoordinator.prepareForConnectLocked(
                        parametersChanged = transition.parametersChanged,
                        isReconnect = isReconnect,
                    )
                    jobsToCancel += timers.cancelAllLocked()
                    transition.replacedParent?.let(jobsToCancel::add)
                    val watchdog = timers.scheduleConnectWatchdogLocked(transition.scope, transition.attempt)
                    ConnectPlan.Proceed(
                        attempt = transition.attempt,
                        watchdog = watchdog,
                        jobsToCancel = jobsToCancel,
                        previousSocketToClose = transition.previousSocketToClose,
                    )
                }
            }
        }

        return when (plan) {
            ConnectPlan.Rejected -> null
            is ConnectPlan.Reused -> plan.generation
            is ConnectPlan.Proceed -> {
                plan.jobsToCancel.forEach(Job::cancel)
                plan.previousSocketToClose?.closeQuietly(
                    WebSocketTransportDefaults.CLOSE_NORMAL,
                    "connection parameters changed",
                )
                plan.watchdog.start()
                startSocket(plan.attempt)
                plan.attempt.ownerGeneration.takeIf { it > 0L }
            }
        }
    }

    private fun startSocket(attempt: WebSocketAttempt) {
        val createdHandle = try {
            socketFactory(
                attempt.endpoint.serverUrl,
                attempt.endpoint.accessToken,
                eventHandler.createCallbacks(attempt),
            )
        } catch (error: Exception) {
            eventHandler.handleConnectException(attempt, error)
            return
        }

        val disposition = synchronized(stateLock) {
            attempts.attachSocketHandle(attempt, createdHandle)
        }
        when (disposition) {
            SocketAttachDisposition.Keep -> Unit
            SocketAttachDisposition.CloseSuperseded -> {
                createdHandle.closeQuietly(WebSocketTransportDefaults.CLOSE_NORMAL, "superseded")
            }
            SocketAttachDisposition.CancelWatchdog -> createdHandle.cancelQuietly()
        }
    }

    private sealed interface ConnectPlan {
        data object Rejected : ConnectPlan
        data class Reused(val generation: Long?) : ConnectPlan
        data class Proceed(
            val attempt: WebSocketAttempt,
            val watchdog: Job,
            val jobsToCancel: List<Job>,
            val previousSocketToClose: WebSocketSocketHandle?,
        ) : ConnectPlan
    }
}
