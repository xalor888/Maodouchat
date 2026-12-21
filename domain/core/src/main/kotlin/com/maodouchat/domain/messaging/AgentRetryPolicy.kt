package com.maodouchat.domain.messaging

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Agent 轮次的单次重试策略。只覆盖限流/超时/5xx/网络这类可重试错误；
 * 鉴权与 4xx 业务错误直接失败。聊天页的 AI 操作走既有 #2438/#2454 自动重试，
 * 不带工具目录，因此不会与本策略叠加。
 */
object AgentRetryPolicy {
    const val MAX_ATTEMPTS = 2
    private const val BASE_BACKOFF_MS = 800L
    private const val MAX_BACKOFF_MS = 8_000L

    fun shouldRetry(result: LocalAiCompletion, completedAttempts: Int): Boolean {
        if (completedAttempts >= MAX_ATTEMPTS) return false
        val error = result as? LocalAiCompletion.Error ?: return false
        return when (AgentErrorPresentationPolicy.classify(error.message)) {
            AgentErrorPresentationPolicy.Kind.RATE_LIMITED,
            AgentErrorPresentationPolicy.Kind.TIMEOUT,
            AgentErrorPresentationPolicy.Kind.SERVER,
            AgentErrorPresentationPolicy.Kind.NETWORK -> true
            else -> false
        }
    }

    /** 第 [nextAttempt] 次重试前的退避：800ms、1600ms、3200ms……上限 8s。 */
    fun backoffMs(nextAttempt: Int): Long {
        val shift = (nextAttempt - 1).coerceIn(0, 10)
        return (BASE_BACKOFF_MS shl shift).coerceAtMost(MAX_BACKOFF_MS)
    }
}

/** 供 UI 显示「正在重试（第 N 次）」；0 表示当前没有重试。 */
object AgentRetryStatus {
    private val _attempt = MutableStateFlow(0)
    val attempt: StateFlow<Int> = _attempt.asStateFlow()

    fun begin(attempt: Int) {
        _attempt.value = attempt.coerceAtLeast(1)
    }

    fun clear() {
        _attempt.value = 0
    }
}
