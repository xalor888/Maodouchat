package com.maodouchat.ai.agent

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf

internal fun interface StreamingFlushScheduler {
    fun schedule(delayMs: Long, action: () -> Unit): () -> Unit
}

internal object MainLooperFlushScheduler : StreamingFlushScheduler {
    private val handler by lazy { Handler(Looper.getMainLooper()) }

    override fun schedule(delayMs: Long, action: () -> Unit): () -> Unit {
        val runnable = Runnable { action() }
        handler.postDelayed(runnable, delayMs.coerceAtLeast(1L))
        return { handler.removeCallbacks(runnable) }
    }
}

/**
 * 流式输出增量缓冲与帧节流发布器。
 *
 * 解决两个热路径问题：
 * 1. 内部用 [StringBuilder] 累积 `TextDelta`，避免长回答每次增量 `String += delta` 的 O(n²) 拷贝；
 * 2. 将增量按最短 [minPublishIntervalMs]（默认 32ms）合并发布到 [streamingText]，窗口内只保留最后一次快照；
 *    同时单独维护 [hasStreaming]（仅在 blank ↔ non-blank 变化时写入一次），避免空态判断订阅整段文本。
 */
internal class AgentStreamingBuffer(
    val streamingText: MutableState<String> = mutableStateOf(""),
    val hasStreaming: MutableState<Boolean> = mutableStateOf(false),
    private val minPublishIntervalMs: Long = DEFAULT_PUBLISH_INTERVAL_MS,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val scheduler: StreamingFlushScheduler = MainLooperFlushScheduler,
) {
    private val lock = Any()
    private val buffer = StringBuilder()
    private var dirty = false
    private var lastPublishMs = UNSET_TIMESTAMP_MS
    private var pendingCancel: (() -> Unit)? = null

    fun append(delta: String) {
        if (delta.isEmpty()) return
        synchronized(lock) {
            buffer.append(delta)
            if (minPublishIntervalMs <= 0L) {
                cancelPendingLocked()
                publishLocked(nowMs())
                return
            }
            val now = nowMs()
            val elapsed = if (lastPublishMs == UNSET_TIMESTAMP_MS) minPublishIntervalMs else now - lastPublishMs
            if (elapsed >= minPublishIntervalMs) {
                cancelPendingLocked()
                publishLocked(now)
            } else {
                dirty = true
                if (pendingCancel == null) {
                    val delay = (minPublishIntervalMs - elapsed).coerceAtLeast(1L)
                    pendingCancel = scheduler.schedule(delay) { flush() }
                }
            }
        }
    }

    fun flush() {
        synchronized(lock) {
            pendingCancel = null
            if (!dirty) return
            publishLocked(nowMs())
        }
    }

    fun clear() {
        synchronized(lock) {
            cancelPendingLocked()
            buffer.setLength(0)
            dirty = false
            lastPublishMs = UNSET_TIMESTAMP_MS
            if (streamingText.value.isNotEmpty()) {
                streamingText.value = ""
            }
            if (hasStreaming.value) {
                hasStreaming.value = false
            }
        }
    }

    /** 切回某个会话时用它的历史缓冲恢复显示：一次性发布，不经过节流窗口。 */
    fun seed(text: String) {
        synchronized(lock) {
            cancelPendingLocked()
            buffer.setLength(0)
            buffer.append(text)
            dirty = false
            lastPublishMs = nowMs()
            publishLocked(lastPublishMs)
        }
    }

    fun currentText(): String = synchronized(lock) { buffer.toString() }

    private fun publishLocked(timestampMs: Long) {
        dirty = false
        lastPublishMs = timestampMs
        val snapshot = buffer.toString()
        if (streamingText.value != snapshot) {
            streamingText.value = snapshot
        }
        val nonBlank = snapshot.isNotBlank()
        if (hasStreaming.value != nonBlank) {
            hasStreaming.value = nonBlank
        }
    }

    private fun cancelPendingLocked() {
        pendingCancel?.invoke()
        pendingCancel = null
    }

    companion object {
        const val DEFAULT_PUBLISH_INTERVAL_MS: Long = 32L
        private const val UNSET_TIMESTAMP_MS: Long = Long.MIN_VALUE
    }
}
