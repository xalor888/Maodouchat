package com.maodouchat.login

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicReference

/**
 * 进程内一次性 OIDC 回调授权码通道。
 *
 * `NotificationIntentConsumer` 解析 `maodouchat://oidc?oidc_code=...` 后投递；
 * `LoginScreen` 观察并原子 `consume(code)` 后交给 `LoginViewModel.exchangeOidcCode(code)`。
 */
internal object OidcCallbackBus {
    private const val ATTEMPT_TTL_MS = 10L * 60L * 1_000L

    data class PendingAttempt(val baseUrl: String, val startedAtMs: Long)

    private val pendingAttempt = AtomicReference<PendingAttempt?>(null)
    private val _pendingCode = MutableStateFlow<String?>(null)
    val pendingCode: StateFlow<String?> = _pendingCode.asStateFlow()

    /** 本机刚发起 OIDC 登录：记录服务器与时间，只有匹配的深链回调才被接受（防 Login CSRF / 跨服误投）。 */
    fun markStarted(baseUrl: String, nowMs: Long = System.currentTimeMillis()) {
        if (baseUrl.isNotBlank()) pendingAttempt.set(PendingAttempt(baseUrl, nowMs))
    }

    fun clearPendingAttempt() {
        pendingAttempt.set(null)
    }

    fun emit(
        code: String,
        currentBaseUrl: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (code.isBlank()) return false
        val attempt = pendingAttempt.get() ?: return false
        val age = nowMs - attempt.startedAtMs
        if (attempt.baseUrl != currentBaseUrl || age < 0L || age > ATTEMPT_TTL_MS) return false
        if (!pendingAttempt.compareAndSet(attempt, null)) return false
        _pendingCode.value = code
        return true
    }

    fun consume(code: String): Boolean = _pendingCode.compareAndSet(code, null)

    fun clear() {
        pendingAttempt.set(null)
        _pendingCode.value = null
    }
}
