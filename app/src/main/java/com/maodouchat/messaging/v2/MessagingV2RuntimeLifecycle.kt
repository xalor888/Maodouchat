package com.maodouchat.messaging.v2

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.coroutineContext

internal fun interface MessagingV2RuntimeJobRegistrar {
    fun launch(block: suspend CoroutineScope.() -> Unit): Job
}

internal class MessagingV2RuntimeLifecycle(
    private val scope: CoroutineScope,
    private val pollIntervalMs: Long,
    private val onSync: suspend (generation: Long) -> Boolean,
    private val onResetState: () -> Unit = {},
    private val onStarted: (generation: Long) -> Unit = {},
    private val onSyncSkipped: () -> Unit = {},
) {
    private val stateLock = Any()
    private val syncMutex = Mutex()
    private val lifecycleJobs = mutableListOf<Job>()
    private val sideEffectJobs = mutableSetOf<Job>()
    private var started = false
    private var lifecycleGeneration = 0L
    private var activeWakeJob: Job? = null
    private var wakeRequested = false

    fun start(bindObservers: MessagingV2RuntimeJobRegistrar.(generation: Long) -> Unit): Boolean {
        val lazyJobs = mutableListOf<Job>()
        val generation = synchronized(stateLock) {
            if (started) return false
            started = true
            val nextGeneration = ++lifecycleGeneration
            val registrar = MessagingV2RuntimeJobRegistrar { block ->
                scope.launch(start = CoroutineStart.LAZY, block = block).also { job ->
                    lifecycleJobs += job
                    lazyJobs += job
                }
            }
            registrar.bindObservers(nextGeneration)
            registrar.launch {
                while (isActive) {
                    syncOnce(nextGeneration)
                    delay(pollIntervalMs)
                }
            }
            nextGeneration
        }
        onStarted(generation)
        lazyJobs.forEach(Job::start)
        return true
    }

    suspend fun stop() {
        val (stoppedGeneration, jobs) = synchronized(stateLock) {
            started = false
            val nextGeneration = ++lifecycleGeneration
            wakeRequested = false
            activeWakeJob = null
            val snapshot = buildList {
                addAll(lifecycleJobs)
                addAll(sideEffectJobs)
            }
            lifecycleJobs.clear()
            sideEffectJobs.clear()
            nextGeneration to snapshot
        }
        onResetState()
        jobs.forEach(Job::cancel)
        jobs.joinAll()
        syncMutex.withLock { }
        val stillStopped = synchronized(stateLock) {
            !started && lifecycleGeneration == stoppedGeneration
        }
        if (stillStopped) {
            onResetState()
        }
    }

    fun isStarted(): Boolean = synchronized(stateLock) { started }

    fun activeGeneration(): Long? = synchronized(stateLock) { lifecycleGeneration.takeIf { started } }

    fun isActiveGeneration(generation: Long): Boolean = synchronized(stateLock) {
        started && lifecycleGeneration == generation
    }

    suspend fun syncNow() {
        val generation = activeGeneration()
        if (generation == null) {
            onSyncSkipped()
            return
        }
        syncOnce(generation)
    }

    suspend fun syncOnce(generation: Long) {
        val shouldWake = syncMutex.withLock {
            if (!isActiveGeneration(generation)) return
            onSync(generation)
        }
        if (shouldWake) {
            wake(generation)
        }
    }

    suspend fun <T> runExclusive(block: suspend () -> T): T = syncMutex.withLock { block() }

    fun wake(expectedGeneration: Long? = null) {
        val jobToStart = synchronized(stateLock) {
            if (!started) return
            if (expectedGeneration != null && expectedGeneration != lifecycleGeneration) return
            val generation = lifecycleGeneration
            wakeRequested = true
            if (activeWakeJob != null) return
            lateinit var wakeJob: Job
            wakeJob = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    drainWakeLoop(generation)
                } finally {
                    synchronized(stateLock) {
                        if (activeWakeJob === wakeJob) {
                            activeWakeJob = null
                        }
                        sideEffectJobs.remove(wakeJob)
                    }
                }
            }
            activeWakeJob = wakeJob
            sideEffectJobs += wakeJob
            wakeJob
        }
        jobToStart.start()
    }

    fun launchScoped(generation: Long, block: suspend CoroutineScope.() -> Unit): Job? {
        val jobToStart = synchronized(stateLock) {
            if (!started || lifecycleGeneration != generation) return null
            lateinit var scopedJob: Job
            scopedJob = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    block()
                } finally {
                    synchronized(stateLock) {
                        sideEffectJobs.remove(scopedJob)
                    }
                }
            }
            sideEffectJobs += scopedJob
            scopedJob
        }
        jobToStart.start()
        return jobToStart
    }

    private suspend fun drainWakeLoop(generation: Long) {
        val self = coroutineContext[Job]
        while (true) {
            val shouldRun = synchronized(stateLock) {
                if (!started || lifecycleGeneration != generation) {
                    wakeRequested = false
                    if (activeWakeJob === self) {
                        activeWakeJob = null
                    }
                    false
                } else if (wakeRequested) {
                    wakeRequested = false
                    true
                } else {
                    if (activeWakeJob === self) {
                        activeWakeJob = null
                    }
                    false
                }
            }
            if (!shouldRun) return
            syncOnce(generation)
        }
    }
}
