package com.maodouchat.network

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal class WebSocketReconnectCoordinator(
    private val stateLock: Any,
    private val attempts: WebSocketConnectionAttempts,
    private val tokenSource: WebSocketTokenSource,
    private val clockMs: () -> Long,
    jitterSource: () -> Double,
    private val onReconnectWithToken: (serverUrl: String, token: String, failedSession: Long) -> Unit,
    private val onAuthDeath: () -> Unit,
) {
    private val backoff = WebSocketBackoffState(jitterSource)
    private val tokenResolver = WebSocketReconnectTokenResolver(tokenSource, clockMs)
    private val refreshCoordinator = WebSocketRefreshReconnectCoordinator(
        scope = { synchronized(stateLock) { attempts.currentScope() } },
        shouldReconnect = { synchronized(stateLock) { attempts.shouldReconnectFlag() } },
        refreshAccessToken = tokenSource::refreshAccessToken,
        isSessionAlive = tokenSource::isSessionAlive,
    )

    private var pendingRefreshSession: Long? = null
    private var reconnectJob: Job? = null

    fun prepareForConnectLocked(parametersChanged: Boolean, isReconnect: Boolean): MutableList<Job> {
        val jobsToCancel = mutableListOf<Job>()
        val previousReconnect = reconnectJob
        reconnectJob = null
        if ((parametersChanged || !isReconnect) && previousReconnect != null) {
            jobsToCancel += previousReconnect
        }
        if (!isReconnect) {
            pendingRefreshSession = null
            backoff.resetAll()
            refreshCoordinator.detachForCancel()?.let(jobsToCancel::add)
        }
        return jobsToCancel
    }

    fun resetForDisconnectLocked(): Job? {
        pendingRefreshSession = null
        reconnectJob = null
        backoff.resetAll()
        return refreshCoordinator.detachForCancel()
    }

    fun onAttemptOpenedLocked(): MutableList<Job> {
        backoff.resetDelayOnly()
        val jobsToCancel = mutableListOf<Job>()
        reconnectJob?.let(jobsToCancel::add)
        reconnectJob = null
        return jobsToCancel
    }

    fun onAttemptStableLocked() {
        backoff.resetAttemptsOnly()
    }

    fun resetRefreshBackoff() {
        refreshCoordinator.resetBackoff()
    }

    fun prepareForTerminationLocked(attemptSession: Long, action: WebSocketRecoveryAction): MutableList<Job> {
        val jobsToCancel = mutableListOf<Job>()
        when (action) {
            WebSocketRecoveryAction.StopAsAuthDead,
            WebSocketRecoveryAction.StopAsNonRecoverable,
            -> {
                pendingRefreshSession = null
                reconnectJob?.let(jobsToCancel::add)
                reconnectJob = null
                refreshCoordinator.detachForCancel()?.let(jobsToCancel::add)
            }
            WebSocketRecoveryAction.RefreshToken -> {
                pendingRefreshSession = attemptSession
            }
            else -> Unit
        }
        return jobsToCancel
    }

    fun executeRecoveryAction(session: Long, action: WebSocketRecoveryAction) {
        when (action) {
            WebSocketRecoveryAction.RefreshToken -> startRefresh(expectedSession = session)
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

    private fun startRefresh(expectedSession: Long) {
        val refreshJobs = synchronized(stateLock) {
            if (pendingRefreshSession != expectedSession || !attempts.isReconnectAllowed(expectedSession)) {
                return@synchronized null
            }
            val currentEndpoint = attempts.currentEndpoint() ?: return@synchronized null
            val scope = attempts.currentScope()
            refreshCoordinator.prepareRefresh(scope, currentEndpoint.accessToken) { outcome ->
                handleRefreshOutcome(expectedSession, outcome)
            }
        } ?: return
        refreshJobs.first?.cancel()
        refreshJobs.second.start()
    }

    private fun handleRefreshOutcome(expectedSession: Long, outcome: WebSocketRefreshOutcome) {
        val reconnectToStart = synchronized(stateLock) {
            val target = pendingRefreshSession ?: return@synchronized null
            if (target != expectedSession || !attempts.isCurrentSession(target)) {
                return@synchronized null
            }
            pendingRefreshSession = null
            when (outcome) {
                is WebSocketRefreshOutcome.Refreshed -> {
                    if (!attempts.shouldReconnectFlag()) return@synchronized null
                    attempts.updateEndpointToken(outcome.accessToken) ?: return@synchronized null
                    prepareReconnectLocked(expectedSession = target, fixedBaseDelayMs = null)
                }
                is WebSocketRefreshOutcome.Retry -> {
                    if (!attempts.shouldReconnectFlag()) return@synchronized null
                    prepareReconnectLocked(expectedSession = target, fixedBaseDelayMs = outcome.delayMs)
                }
                WebSocketRefreshOutcome.SessionDead -> {
                    attempts.stopReconnecting()
                    null
                }
            }
        }
        reconnectToStart?.start()
    }

    private fun scheduleReconnect(expectedSession: Long, fixedBaseDelayMs: Long?) {
        val job = synchronized(stateLock) {
            prepareReconnectLocked(expectedSession, fixedBaseDelayMs)
        }
        job?.start()
    }

    private fun prepareReconnectLocked(expectedSession: Long, fixedBaseDelayMs: Long?): Job? {
        if (!attempts.isReconnectAllowed(expectedSession)) return null
        if (reconnectJob?.isActive == true) return null
        val currentEndpoint = attempts.currentEndpoint() ?: return null
        val delayMs = if (fixedBaseDelayMs != null) {
            backoff.nextFixedDelayMs(fixedBaseDelayMs)
        } else {
            backoff.nextExponentialDelayMs()
        }
        val launched = attempts.currentScope().launch(start = CoroutineStart.LAZY) {
            runReconnect(currentEndpoint.serverUrl, expectedSession, delayMs)
        }
        reconnectJob = launched
        return launched
    }

    private suspend fun runReconnect(url: String, failedSession: Long, delayMs: Long) {
        delay(delayMs)
        val fallbackToken = synchronized(stateLock) {
            if (!attempts.isReconnectAllowed(failedSession)) return@synchronized null
            if (attempts.isConnected()) return@synchronized null
            attempts.currentEndpoint()?.accessToken
        } ?: return

        when (val tokenResult = tokenResolver.resolve(fallbackToken)) {
            is WebSocketReconnectTokenResult.UseToken -> {
                onReconnectWithToken(url, tokenResult.accessToken, failedSession)
            }
            WebSocketReconnectTokenResult.SessionDead -> {
                synchronized(stateLock) {
                    attempts.stopReconnectingIfCurrent(failedSession)
                }
            }
        }
    }
}
