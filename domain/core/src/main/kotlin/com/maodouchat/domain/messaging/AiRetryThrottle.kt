package com.maodouchat.domain.messaging

import kotlinx.coroutines.delay

// 限流窗口簇：每个 chatId 的最小调用间隔 + 全局 60 分钟调用上限；进程级状态，登出/换号时清空。
internal object AiRetryThrottle {

    private val perChatLastCall = HashMap<String, Long>()
    private val globalWindow = ArrayDeque<Long>(GLOBAL_WINDOW_SIZE + 1)

    private fun nowMs(): Long = System.currentTimeMillis()

    /** 是否可以立即调用 — 返回 true 表示可以执行；false 表示必须等 [delayMs] 毫秒。 */
    fun canCallNow(chatId: String, category: AiRetryPolicyCategory): Boolean =
        canCallNowAt(chatId, category, nowMs())

    @Synchronized
    internal fun canCallNowAt(chatId: String, category: AiRetryPolicyCategory, now: Long): Boolean {
        val minInterval = minIntervalMs(category)
        val key = throttleKey(chatId, category)
        perChatLastCall[key]?.let { last ->
            if (now - last < minInterval) return false
        }
        // 全局窗口：60 分钟内最多 240 次调用
        pruneGlobalWindow(now)
        if (globalWindow.size >= GLOBAL_WINDOW_SIZE) return false
        return true
    }

    fun recordCall(chatId: String, category: AiRetryPolicyCategory) =
        recordCallAt(chatId, category, nowMs())

    @Synchronized
    internal fun recordCallAt(chatId: String, category: AiRetryPolicyCategory, now: Long) {
        if (perChatLastCall.size > MAX_TRACKED_CHAT_KEYS) {
            val cutoff = now - GLOBAL_WINDOW_MS
            perChatLastCall.entries.removeIf { it.value < cutoff }
        }
        perChatLastCall[throttleKey(chatId, category)] = now
        globalWindow.addLast(now)
    }

    fun remainingDelayMs(chatId: String, category: AiRetryPolicyCategory): Long =
        remainingDelayMsAt(chatId, category, nowMs())

    @Synchronized
    internal fun remainingDelayMsAt(chatId: String, category: AiRetryPolicyCategory, now: Long): Long {
        val minInterval = minIntervalMs(category)
        val key = throttleKey(chatId, category)
        val perChat = perChatLastCall[key]?.let { last ->
            (minInterval - (now - last)).coerceAtLeast(0L)
        } ?: 0L
        pruneGlobalWindow(now)
        val global = if (globalWindow.size >= GLOBAL_WINDOW_SIZE) {
            val oldest = globalWindow.first()
            (GLOBAL_WINDOW_MS - (now - oldest)).coerceAtLeast(1L)
        } else {
            0L
        }
        return maxOf(perChat, global)
    }

    suspend fun awaitBackoff(chatId: String, category: AiRetryPolicyCategory) {
        val remaining = remainingDelayMs(chatId, category)
        if (remaining > 0) delay(remaining)
    }

    /** Drop process-local rate windows so logout / account switch cannot throttle the next owner. */
    @Synchronized
    fun clearSession() {
        perChatLastCall.clear()
        globalWindow.clear()
    }

    @Synchronized
    internal fun trackedChatKeyCount(): Int = perChatLastCall.size

    private fun minIntervalMs(category: AiRetryPolicyCategory): Long = when (category) {
        AiRetryPolicyCategory.LIGHT -> LIGHT_MIN_INTERVAL_MS
        AiRetryPolicyCategory.HEAVY -> HEAVY_MIN_INTERVAL_MS
    }

    private fun throttleKey(chatId: String, category: AiRetryPolicyCategory): String = "$category:$chatId"

    private fun pruneGlobalWindow(now: Long) {
        while (globalWindow.isNotEmpty() && now - globalWindow.first() > GLOBAL_WINDOW_MS) {
            globalWindow.removeFirst()
        }
    }

    private const val LIGHT_MIN_INTERVAL_MS = 30_000L
    private const val HEAVY_MIN_INTERVAL_MS = 60_000L
    internal const val GLOBAL_WINDOW_MS = 60L * 60_000L
    internal const val GLOBAL_WINDOW_SIZE = 240
    internal const val MAX_TRACKED_CHAT_KEYS = 2_048
}
