package com.maodouchat.ai.agent

import android.content.Context
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.snapshots.SnapshotStateList
import com.maodouchat.domain.messaging.AgentSession
import kotlinx.coroutines.CompletableDeferred

/**
 * 会话快照与串行落盘：从 `MaodouAgentService` 拆出，Service 只保留公开入口。
 *
 * 落盘一律经单个消费者协程串行执行——同一会话的多次快照按入队顺序写，
 * 后写的一定更新，不会被旧快照反超覆盖。快照在调用线程同步拍好，
 * 磁盘写只认这份快照，不会在写时才读一次可变状态。
 */
internal class MaodouAgentPersistence(
    private val sessions: SnapshotStateList<AgentSession>,
    private val currentSessionId: MutableState<String?>,
    private val turnRouting: MaodouAgentTurnRouting,
    persistScope: () -> kotlinx.coroutines.CoroutineScope?,
    private val accountGate: () -> MaodouAgentAccountGuard.Gate,
) {
    private val writeQueue = AgentSessionWriteQueue(
        scopeProvider = persistScope,
        writer = { appContext, session -> LocalAiSessionStorage.saveSession(appContext, session) },
        replaceAllWriter = { appContext, allSessions ->
            LocalAiSessionStorage.saveSessions(appContext, allSessions)
        },
    )

    fun snapshotCurrentSession(): AgentSession? {
        val id = currentSessionId.value ?: return null
        return turnRouting.snapshot(id)
    }

    fun persistAsync(context: Context) {
        val snapshot = snapshotCurrentSession() ?: return
        enqueueWrite(context, snapshot)
    }

    fun persistAsyncFor(context: Context, turnSessionId: String?) {
        val snapshot = turnSessionId?.let(turnRouting::snapshot) ?: snapshotCurrentSession() ?: return
        enqueueWrite(context, snapshot)
    }

    suspend fun persistSuspend(context: Context) {
        val snapshot = snapshotCurrentSession() ?: return
        enqueueWrite(context, snapshot).await()
    }

    suspend fun persistSuspendFor(context: Context, turnSessionId: String?) {
        val snapshot = turnSessionId?.let(turnRouting::snapshot) ?: snapshotCurrentSession() ?: return
        enqueueWrite(context, snapshot).await()
    }

    /**
     * 新会话落盘：先按 `retainRecent` 全量重排一次，把最旧的一条裁掉、
     * 序号归一——否则增量插入的第一条会被上限裁剪掉、留下一个序号空洞。
     */
    fun persistNewSession(context: Context) {
        val snapshot = snapshotCurrentSession() ?: return
        enqueueWrite(context, snapshot, allSessions = sessions.toList())
    }

    suspend fun awaitIdle() = writeQueue.awaitIdle()

    fun idleWaitCallsForTest(): Int = writeQueue.idleWaitCallsForTest()

    fun persistForTest(context: Context): CompletableDeferred<Unit> {
        val snapshot = snapshotCurrentSession()
            ?: return CompletableDeferred<Unit>().also { it.complete(Unit) }
        return enqueueWrite(context, snapshot)
    }

    fun reset() = writeQueue.reset()

    private fun enqueueWrite(
        context: Context,
        session: AgentSession,
        allSessions: List<AgentSession>? = null,
    ): CompletableDeferred<Unit> {
        val gate = accountGate()
        return writeQueue.enqueue(context, session, allSessions, gate::mayContinue)
    }
}
