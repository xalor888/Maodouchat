package com.maodouchat.network

import com.maodouchat.core.model.TypingPayload
import com.maodouchat.core.model.WebSocketErrorKind
import com.maodouchat.core.model.WebSocketEvent
import com.maodouchat.core.model.WsMessage
import com.maodouchat.core.realtime.WebSocketSessionGate
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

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

internal class WebSocketConnectionLifecycle(
    private val socketFactory: (url: String, token: String, callbacks: WebSocketSocketCallbacks) -> WebSocketSocketHandle,
    private val tokenSource: WebSocketTokenSource,
    private val onEvent: (generation: Long, event: WebSocketEvent) -> Unit,
    private val onError: (generation: Long, kind: WebSocketErrorKind, cause: Throwable) -> Unit,
    private val onAuthDeath: () -> Unit,
    private val logWarning: (message: String, cause: Throwable?) -> Unit = { _, _ -> },
    private val json: Json = webSocketTransportJson,
    private val clockMs: () -> Long = System::currentTimeMillis,
    jitterSource: () -> Double = Math::random,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val stateLock = Any()
    private val sessionGate = WebSocketSessionGate()
    private val lastTrafficAtMs = AtomicLong(0L)
    private val backoff = WebSocketBackoffState(jitterSource)

    @Volatile
    private var shouldReconnectFlag = false

    @Volatile
    private var connectionParent: Job = SupervisorJob()

    private var endpoint: WebSocketEndpoint? = null
    private var activeAttempt: SocketAttempt? = null
    private var connectionGeneration = 0L
    private var pendingRefreshSession: Long? = null
    private var reconnectJob: Job? = null
    private var heartbeatJob: Job? = null
    private var connectWatchdogJob: Job? = null
    private var stabilityResetJob: Job? = null

    private val refreshCoordinator = WebSocketRefreshReconnectCoordinator(
        scope = { currentScope() },
        shouldReconnect = { shouldReconnectFlag },
        currentAccessToken = { synchronized(stateLock) { endpoint?.accessToken } },
        refreshAccessToken = { failedToken -> tokenSource.refreshAccessToken(failedToken) },
        isSessionAlive = { tokenSource.isSessionAlive() },
        onRefreshedToken = ::handleRefreshedToken,
        onRefreshFailureRetry = ::handleRefreshFailureRetry,
        onSessionDead = ::handleRefreshSessionDead,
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
        val socketToClose: WebSocketSocketHandle?
        synchronized(stateLock) {
            shouldReconnectFlag = false
            pendingRefreshSession = null
            sessionGate.invalidate()
            connectionParent.cancel()
            refreshCoordinator.cancel()
            clearAllJobRefsLocked()
            lastTrafficAtMs.set(0L)
            backoff.resetAll()
            endpoint = null
            val previousAttempt = activeAttempt
            socketToClose = previousAttempt?.handle
            previousAttempt?.terminated = true
            previousAttempt?.connected = false
            activeAttempt = null
        }
        runCatching { socketToClose?.close(WebSocketTransportDefaults.CLOSE_NORMAL, "signed out") }
    }

    fun isConnected(): Boolean = synchronized(stateLock) {
        activeAttempt?.let { it.connected && !it.terminated } == true
    }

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

    private fun connectedHandle(): WebSocketSocketHandle? = synchronized(stateLock) {
        activeAttempt?.takeIf { it.connected && !it.terminated }?.handle
    }

    private fun currentScope(): CoroutineScope = CoroutineScope(connectionParent + dispatcher)

    private fun resetConnectionScopeLocked() {
        if (connectionParent.isActive) connectionParent.cancel()
        connectionParent = SupervisorJob()
    }

    private fun connectInternal(
        newServerUrl: String,
        newToken: String,
        isReconnect: Boolean,
        reconnectSession: Long?,
    ): Long? {
        val prepareResult = synchronized(stateLock) {
            if (isReconnect && !shouldReconnectFlag) return@synchronized ConnectPlan.Rejected
            if (isReconnect && reconnectSession != null && !sessionGate.isCurrent(reconnectSession)) {
                return@synchronized ConnectPlan.Rejected
            }
            if (newToken.isBlank()) return@synchronized ConnectPlan.Rejected
            if (!connectionParent.isActive) resetConnectionScopeLocked()

            val newEndpoint = WebSocketEndpoint(newServerUrl, newToken)
            val previousEndpoint = endpoint
            val parametersChanged = previousEndpoint != newEndpoint
            val current = activeAttempt
            val isActive = current != null && !current.terminated
            if (!parametersChanged && isActive) {
                return@synchronized ConnectPlan.Reused(current.ownerGeneration.takeIf { it > 0L })
            }

            val jobsToCancel = mutableListOf<Job>()
            val previousSocketToClose: WebSocketSocketHandle?
            if (parametersChanged || !isReconnect) {
                reconnectJob?.let(jobsToCancel::add)
                reconnectJob = null
            } else {
                reconnectJob = null
            }
            jobsToCancel += cancelConnectionTimersLocked()
            if (parametersChanged && current != null) {
                previousSocketToClose = current.handle
                current.terminated = true
                current.connected = false
            } else {
                previousSocketToClose = null
            }

            val session = sessionGate.nextSession()
            if (!isReconnect) {
                connectionGeneration += 1L
                pendingRefreshSession = null
                refreshCoordinator.cancel()
                backoff.resetAll()
            }
            val attempt = SocketAttempt(
                session = session,
                ownerGeneration = connectionGeneration,
                endpoint = newEndpoint,
            )
            activeAttempt = attempt
            endpoint = newEndpoint
            shouldReconnectFlag = true

            val watchdog = currentScope().launch(start = CoroutineStart.LAZY) {
                runConnectWatchdog(attempt)
            }
            connectWatchdogJob = watchdog
            ConnectPlan.Proceed(
                attempt = attempt,
                watchdog = watchdog,
                jobsToCancel = jobsToCancel,
                previousSocketToClose = previousSocketToClose,
            )
        }

        return when (prepareResult) {
            ConnectPlan.Rejected -> null
            is ConnectPlan.Reused -> prepareResult.generation
            is ConnectPlan.Proceed -> {
                prepareResult.jobsToCancel.forEach(Job::cancel)
                runCatching {
                    prepareResult.previousSocketToClose?.close(
                        WebSocketTransportDefaults.CLOSE_NORMAL,
                        "connection parameters changed",
                    )
                }
                prepareResult.watchdog.start()
                startSocket(prepareResult.attempt)
                prepareResult.attempt.ownerGeneration.takeIf { it > 0L }
            }
        }
    }

    private fun startSocket(attempt: SocketAttempt) {
        val createdHandle = try {
            socketFactory(
                attempt.endpoint.serverUrl,
                attempt.endpoint.accessToken,
                createCallbacks(attempt),
            )
        } catch (error: Exception) {
            handleConnectException(attempt, error)
            return
        }

        val closeReason = synchronized(stateLock) {
            val stillActive = activeAttempt === attempt &&
                sessionGate.isCurrent(attempt.session) &&
                shouldReconnectFlag
            when {
                !stillActive -> "superseded"
                attempt.terminated -> null
                attempt.watchdogTimedOut -> {
                    attempt.handle = createdHandle
                    "watchdog"
                }
                else -> {
                    if (attempt.handle == null) attempt.handle = createdHandle
                    null
                }
            }
        }
        when (closeReason) {
            "superseded" -> runCatching {
                createdHandle.close(WebSocketTransportDefaults.CLOSE_NORMAL, "superseded")
            }
            "watchdog" -> runCatching { createdHandle.cancel() }
        }
    }

    private fun createCallbacks(attempt: SocketAttempt): WebSocketSocketCallbacks =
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

    private fun handleOpen(attempt: SocketAttempt, socket: WebSocketSocketHandle) {
        val openResult = synchronized(stateLock) {
            val stillActive = activeAttempt === attempt &&
                !attempt.terminated &&
                sessionGate.isCurrent(attempt.session) &&
                shouldReconnectFlag
            if (!stillActive) {
                return@synchronized OpenPlan.Superseded
            }
            if (attempt.handle == null) attempt.handle = socket
            attempt.connected = true
            lastTrafficAtMs.set(clockMs())
            backoff.resetDelayOnly()
            val jobsToCancel = mutableListOf<Job>()
            reconnectJob?.let(jobsToCancel::add)
            reconnectJob = null
            jobsToCancel += cancelConnectionTimersLocked()
            val heartbeat = currentScope().launch(start = CoroutineStart.LAZY) {
                runHeartbeat(attempt)
            }
            val stability = currentScope().launch(start = CoroutineStart.LAZY) {
                runStabilityReset(attempt)
            }
            heartbeatJob = heartbeat
            stabilityResetJob = stability
            OpenPlan.Accepted(jobsToCancel, heartbeat, stability)
        }

        when (openResult) {
            OpenPlan.Superseded -> runCatching {
                socket.close(WebSocketTransportDefaults.CLOSE_NORMAL, "superseded")
            }
            is OpenPlan.Accepted -> {
                openResult.jobsToCancel.forEach(Job::cancel)
                refreshCoordinator.resetBackoff()
                openResult.heartbeat.start()
                openResult.stability.start()
                onEvent(attempt.ownerGeneration, WebSocketEvent.Connected(true))
            }
        }
    }

    private fun handleMessage(attempt: SocketAttempt, text: String) {
        val accepted = synchronized(stateLock) {
            activeAttempt === attempt &&
                !attempt.terminated &&
                sessionGate.isCurrent(attempt.session)
        }
        if (!accepted) return
        lastTrafficAtMs.set(clockMs())
        when (val result = WebSocketMessageDecoder.decodeEnvelope(text, json)) {
            is WebSocketDecodeResult.Event -> onEvent(attempt.ownerGeneration, result.event)
            is WebSocketDecodeResult.Error -> onError(attempt.ownerGeneration, result.kind, result.cause)
            null -> Unit
        }
    }

    private fun handleClosing(
        attempt: SocketAttempt,
        socket: WebSocketSocketHandle,
        code: Int,
        reason: String,
    ) {
        runCatching { socket.close(WebSocketTransportDefaults.CLOSE_NORMAL, null) }
        val termination = terminateAttempt(attempt) {
            WebSocketRecoveryPolicy.onClosing(code, reason, shouldReconnectFlag)
        } ?: return
        termination.jobsToCancel.forEach(Job::cancel)
        onEvent(attempt.ownerGeneration, WebSocketEvent.Disconnected)
        executeRecoveryAction(attempt.session, termination.action)
    }

    private fun handleFailure(
        attempt: SocketAttempt,
        error: Throwable,
        httpCode: Int?,
        retryAfterHeader: String?,
    ) {
        val termination = terminateAttempt(attempt) {
            WebSocketRecoveryPolicy.onFailure(error, httpCode, retryAfterHeader, shouldReconnectFlag)
        } ?: return
        termination.jobsToCancel.forEach(Job::cancel)
        onError(attempt.ownerGeneration, WebSocketErrorKind.CONNECTION, error)
        onEvent(attempt.ownerGeneration, WebSocketEvent.Disconnected)
        executeRecoveryAction(attempt.session, termination.action)
    }

    private fun handleConnectException(attempt: SocketAttempt, error: Exception) {
        val termination = terminateAttempt(attempt) {
            WebSocketRecoveryPolicy.onConnectException(error, shouldReconnectFlag)
        } ?: return
        termination.jobsToCancel.forEach(Job::cancel)
        onError(attempt.ownerGeneration, WebSocketErrorKind.CONNECTION, error)
        executeRecoveryAction(attempt.session, termination.action)
    }

    private fun terminateAttempt(
        attempt: SocketAttempt,
        decideAction: () -> WebSocketRecoveryAction,
    ): TerminationPlan? = synchronized(stateLock) {
        if (activeAttempt !== attempt || attempt.terminated || !sessionGate.isCurrent(attempt.session)) {
            return@synchronized null
        }
        attempt.terminated = true
        attempt.connected = false
        val jobsToCancel = cancelConnectionTimersLocked()
        val action = decideAction()
        when (action) {
            WebSocketRecoveryAction.StopAsAuthDead,
            WebSocketRecoveryAction.StopAsNonRecoverable,
            -> {
                shouldReconnectFlag = false
                pendingRefreshSession = null
                reconnectJob?.let(jobsToCancel::add)
                reconnectJob = null
                refreshCoordinator.cancel()
            }
            WebSocketRecoveryAction.RefreshToken -> {
                pendingRefreshSession = attempt.session
            }
            else -> Unit
        }
        TerminationPlan(jobsToCancel, action)
    }

    private fun executeRecoveryAction(session: Long, action: WebSocketRecoveryAction) {
        when (action) {
            WebSocketRecoveryAction.RefreshToken -> refreshCoordinator.refreshThenReconnect()
            WebSocketRecoveryAction.StopAsAuthDead -> onAuthDeath()
            WebSocketRecoveryAction.StopAsNonRecoverable -> Unit
            is WebSocketRecoveryAction.ScheduleReconnectWithDelay -> {
                scheduleReconnect(expectedSession = session, fixedBaseDelayMs = action.baseDelayMs)
            }
            WebSocketRecoveryAction.ScheduleReconnect -> {
                scheduleReconnect(expectedSession = session, fixedBaseDelayMs = null)
            }
            WebSocketRecoveryAction.Ignore -> Unit
        }
    }

    private fun handleRefreshedToken(refreshed: String) {
        val session = synchronized(stateLock) {
            val target = pendingRefreshSession ?: return@synchronized null
            if (!shouldReconnectFlag || !sessionGate.isCurrent(target)) return@synchronized null
            val currentEndpoint = endpoint ?: return@synchronized null
            pendingRefreshSession = null
            endpoint = currentEndpoint.copy(accessToken = refreshed)
            target
        } ?: return
        scheduleReconnect(expectedSession = session, fixedBaseDelayMs = null)
    }

    private fun handleRefreshFailureRetry(delayMs: Long) {
        val session = synchronized(stateLock) {
            val target = pendingRefreshSession ?: return@synchronized null
            if (!shouldReconnectFlag || !sessionGate.isCurrent(target)) return@synchronized null
            pendingRefreshSession = null
            target
        } ?: return
        scheduleReconnect(expectedSession = session, fixedBaseDelayMs = delayMs)
    }

    private fun handleRefreshSessionDead() {
        synchronized(stateLock) {
            val target = pendingRefreshSession ?: return@synchronized
            if (sessionGate.isCurrent(target)) {
                pendingRefreshSession = null
                shouldReconnectFlag = false
            }
        }
    }

    private fun scheduleReconnect(expectedSession: Long, fixedBaseDelayMs: Long?) {
        val job = synchronized(stateLock) {
            if (!shouldReconnectFlag || !sessionGate.isCurrent(expectedSession)) return@synchronized null
            if (reconnectJob?.isActive == true) return@synchronized null
            val currentEndpoint = endpoint ?: return@synchronized null
            val delayMs = if (fixedBaseDelayMs != null) {
                backoff.nextFixedDelayMs(fixedBaseDelayMs)
            } else {
                backoff.nextExponentialDelayMs()
            }
            val launched = currentScope().launch(start = CoroutineStart.LAZY) {
                runReconnect(currentEndpoint.serverUrl, expectedSession, delayMs)
            }
            reconnectJob = launched
            launched
        }
        job?.start()
    }

    private suspend fun runReconnect(url: String, failedSession: Long, delayMs: Long) {
        delay(delayMs)
        val reconnectCheck = synchronized(stateLock) {
            if (!shouldReconnectFlag || !sessionGate.isCurrent(failedSession)) return@synchronized null
            if (activeAttempt?.let { it.connected && !it.terminated } == true) return@synchronized null
            ReconnectCheck(endpoint?.accessToken)
        } ?: return

        when (val tokenResult = resolveReconnectToken(reconnectCheck.fallbackToken)) {
            is ReconnectTokenResult.UseToken -> {
                connectInternal(
                    newServerUrl = url,
                    newToken = tokenResult.accessToken,
                    isReconnect = true,
                    reconnectSession = failedSession,
                )
            }
            ReconnectTokenResult.SessionDead -> {
                synchronized(stateLock) {
                    if (sessionGate.isCurrent(failedSession)) {
                        shouldReconnectFlag = false
                    }
                }
            }
        }
    }

    private suspend fun resolveReconnectToken(fallbackToken: String?): ReconnectTokenResult {
        val hasManagedSession = tokenSource.hasManagedSession()
        val currentToken = if (hasManagedSession) {
            tokenSource.currentAccessToken(fallbackToken)?.takeIf(String::isNotBlank)
        } else {
            fallbackToken?.takeIf(String::isNotBlank)
        } ?: return ReconnectTokenResult.SessionDead

        if (!hasManagedSession) return ReconnectTokenResult.UseToken(currentToken)
        val expiresAt = tokenSource.accessTokenExpiresAtMs()
        val stale = expiresAt > 0L &&
            expiresAt <= clockMs() + WebSocketTransportDefaults.ACCESS_TOKEN_REFRESH_LEEWAY_MS
        if (!stale) return ReconnectTokenResult.UseToken(currentToken)

        val refreshed = try {
            tokenSource.refreshAccessToken(currentToken)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            null
        }
        return when {
            !refreshed.isNullOrBlank() -> ReconnectTokenResult.UseToken(refreshed)
            tokenSource.isSessionAlive() -> ReconnectTokenResult.UseToken(currentToken)
            else -> ReconnectTokenResult.SessionDead
        }
    }

    private suspend fun runConnectWatchdog(attempt: SocketAttempt) {
        delay(WebSocketTransportDefaults.CONNECT_WATCHDOG_MS)
        val socketToCancel = synchronized(stateLock) {
            val stillWaiting = activeAttempt === attempt &&
                !attempt.connected &&
                !attempt.terminated &&
                sessionGate.isCurrent(attempt.session) &&
                shouldReconnectFlag
            if (!stillWaiting) return@synchronized null
            attempt.watchdogTimedOut = true
            attempt.handle
        } ?: return
        logWarning(
            "connect watchdog: not open after ${WebSocketTransportDefaults.CONNECT_WATCHDOG_MS}ms, cancelling attempt",
            null,
        )
        runCatching { socketToCancel.cancel() }
    }

    private suspend fun runHeartbeat(attempt: SocketAttempt) {
        while (shouldReconnectFlag && sessionGate.isCurrent(attempt.session)) {
            delay(WebSocketTransportDefaults.HEARTBEAT_INTERVAL_MS)
            val handle = synchronized(stateLock) {
                val stillHealthy = shouldReconnectFlag &&
                    sessionGate.isCurrent(attempt.session) &&
                    activeAttempt === attempt &&
                    attempt.connected &&
                    !attempt.terminated
                if (stillHealthy) attempt.handle else null
            } ?: return
            val now = clockMs()
            val staleFor = now - lastTrafficAtMs.get()
            if (staleFor >= WebSocketTransportDefaults.HEARTBEAT_DEAD_AFTER_MS) {
                logWarning("heartbeat: no traffic for ${staleFor}ms, closing stale connection", null)
                runCatching { handle.cancel() }
                return
            }
            val ping = json.encodeToString(WsMessage.serializer(), WsMessage("PING", now.toString()))
            runCatching { handle.send(ping) }
        }
    }

    private suspend fun runStabilityReset(attempt: SocketAttempt) {
        delay(WebSocketTransportDefaults.STABLE_CONNECTION_RESET_MS)
        synchronized(stateLock) {
            if (activeAttempt === attempt &&
                attempt.connected &&
                !attempt.terminated &&
                sessionGate.isCurrent(attempt.session)
            ) {
                backoff.resetAttemptsOnly()
            }
        }
    }

    private fun cancelConnectionTimersLocked(): MutableList<Job> {
        val jobs = mutableListOf<Job>()
        heartbeatJob?.let(jobs::add)
        heartbeatJob = null
        connectWatchdogJob?.let(jobs::add)
        connectWatchdogJob = null
        stabilityResetJob?.let(jobs::add)
        stabilityResetJob = null
        return jobs
    }

    private fun clearAllJobRefsLocked() {
        reconnectJob = null
        heartbeatJob = null
        connectWatchdogJob = null
        stabilityResetJob = null
    }

    private class SocketAttempt(
        val session: Long,
        val ownerGeneration: Long,
        val endpoint: WebSocketEndpoint,
    ) {
        var handle: WebSocketSocketHandle? = null
        var connected: Boolean = false
        var terminated: Boolean = false
        var watchdogTimedOut: Boolean = false
    }

    private data class ReconnectCheck(val fallbackToken: String?)

    private sealed interface ReconnectTokenResult {
        data class UseToken(val accessToken: String) : ReconnectTokenResult
        data object SessionDead : ReconnectTokenResult
    }

    private sealed interface ConnectPlan {
        data object Rejected : ConnectPlan
        data class Reused(val generation: Long?) : ConnectPlan
        data class Proceed(
            val attempt: SocketAttempt,
            val watchdog: Job,
            val jobsToCancel: List<Job>,
            val previousSocketToClose: WebSocketSocketHandle?,
        ) : ConnectPlan
    }

    private sealed interface OpenPlan {
        data object Superseded : OpenPlan
        data class Accepted(
            val jobsToCancel: List<Job>,
            val heartbeat: Job,
            val stability: Job,
        ) : OpenPlan
    }

    private data class TerminationPlan(
        val jobsToCancel: List<Job>,
        val action: WebSocketRecoveryAction,
    )
}
