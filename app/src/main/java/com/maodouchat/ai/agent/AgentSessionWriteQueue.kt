package com.maodouchat.ai.agent

import android.content.Context
import com.maodouchat.domain.messaging.AgentSession
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * 会话落盘队列：调用线程只拍快照并入队，磁盘写由单个消费者在后台串行执行。
 *
 * 为什么单消费者：同一会话的高频落盘（发送、工具轮、最终回复）必须按快照产生
 * 的顺序写，后写的更新；并发写会让旧快照反超、覆盖新内容。
 * 为什么不在调用线程写：旧实现 `persist` 在 Main 上 `runBlocking` 写整个库，
 * 会话越长主线程卡得越久（12 会话 × 200 条消息实测 ~2-6ms，慢磁盘放大到百毫秒）。
 */
internal class AgentSessionWriteQueue(
    private val scopeProvider: () -> CoroutineScope?,
    private val writer: suspend (Context, AgentSession) -> Unit,
    private val replaceAllWriter: (Context, List<AgentSession>) -> Unit,
) {
    private class Write(
        val appContext: Context,
        val session: AgentSession,
        val done: CompletableDeferred<Unit>,
        /** 新会话首次落盘要带整份快照做一次全量重排；回复走单行增量时为 null。 */
        val allSessions: List<AgentSession>?,
        val canWrite: () -> Boolean,
    )

    private val queue = Channel<Write>(Channel.UNLIMITED)
    private val lock = Any()
    private val pending = AtomicInteger(0)
    /** 队列排空时完成；等待者通过它挂起，而不是按毫秒轮询。 */
    private var idleSignal: CompletableDeferred<Unit>? = null
    private val idleWaitCalls = AtomicInteger(0)
    private var loopJob: Job? = null

    /** 非阻塞入队；返回本次写入的完成信号。 */
    fun enqueue(
        context: Context,
        session: AgentSession,
        allSessions: List<AgentSession>? = null,
        canWrite: () -> Boolean = { true },
    ): CompletableDeferred<Unit> {
        val done = CompletableDeferred<Unit>()
        pending.incrementAndGet()
        val sent = queue.trySend(Write(context.applicationContext, session, done, allSessions, canWrite))
        if (sent.isFailure) {
            completeOneWrite()
            done.complete(Unit)
            return done
        }
        if (!ensureLoop()) {
            // 没有可用的落盘 scope：本进程无法写盘，直接完成以免调用方永远等待。
            completeOneWrite()
            done.complete(Unit)
        }
        return done
    }

    /** 等待当前已入队的写入全部完成（测试与收尾用；生产路径不阻塞主线程等待）。 */
    suspend fun awaitIdle() {
        while (true) {
            val signal = synchronized(lock) {
                if (pending.get() == 0) return
                idleSignal ?: CompletableDeferred<Unit>().also { idleSignal = it }
            }
            idleWaitCalls.incrementAndGet()
            signal.await()
        }
    }

    /** 测试诊断：awaitIdle 挂起等待的次数；忙等实现下会随等待毫秒数线性增长。 */
    internal fun idleWaitCallsForTest(): Int = idleWaitCalls.get()

    /** 测试用：取消消费者并丢弃队列，避免用例之间互相污染。 */
    fun reset() {
        synchronized(lock) {
            loopJob?.cancel()
            loopJob = null
            pending.set(0)
            idleSignal?.complete(Unit)
            idleSignal = null
            idleWaitCalls.set(0)
            while (true) {
                val queued = queue.tryReceive().getOrNull() ?: break
                queued.done.complete(Unit)
            }
        }
    }

    private fun ensureLoop(): Boolean {
        synchronized(lock) {
            if (loopJob?.isActive == true) return true
            val scope = scopeProvider() ?: return false
            loopJob = scope.launch {
                for (write in queue) {
                    runCatching {
                        if (!write.canWrite()) return@runCatching
                        if (write.allSessions != null) {
                            replaceAllWriter(write.appContext, write.allSessions)
                        } else {
                            writer(write.appContext, write.session)
                        }
                    }
                    completeOneWrite()
                    write.done.complete(Unit)
                }
            }
            return true
        }
    }

    private fun completeOneWrite() {
        synchronized(lock) {
            val left = pending.decrementAndGet()
            if (left == 0) {
                idleSignal?.complete(Unit)
                idleSignal = null
            }
        }
    }
}
