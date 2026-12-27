package com.maodouchat.login

import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicReference

/**
 * 一次性 OIDC 回调授权码通道。
 *
 * `pendingAttempt`（仅含 `baseUrl` 与 `startedAtMs`，不存授权码或敏感 token）同时写入内存与
 * `SharedPreferences`，避免系统回收进程后浏览器回调到达时丢失发起态；`pendingCode` 仍为进程内
 * 一次性 `StateFlow`。
 *
 * `NotificationIntentConsumer` 解析 `maodouchat://oidc?oidc_code=...` 后投递；
 * `LoginScreen` 观察并原子 `consume(code)` 后交给 `LoginViewModel.exchangeOidcCode(code)`。
 */
internal object OidcCallbackBus {
    internal const val PREFS_NAME = "oidc_pending_attempt"
    internal const val KEY_BASE_URL = "base_url"
    internal const val KEY_STARTED_AT_MS = "started_at_ms"
    private const val ATTEMPT_TTL_MS = 10L * 60L * 1_000L

    data class PendingAttempt(val baseUrl: String, val startedAtMs: Long)

    private val lock = Any()
    private val pendingAttempt = AtomicReference<PendingAttempt?>(null)
    private val _pendingCode = MutableStateFlow<String?>(null)
    val pendingCode: StateFlow<String?> = _pendingCode.asStateFlow()

    /** 本机刚发起 OIDC 登录：记录服务器与时间到内存与 SharedPreferences，只有匹配的深链回调才被接受（防 Login CSRF / 跨服误投）。 */
    fun markStarted(
        context: Context,
        baseUrl: String,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        if (baseUrl.isBlank()) return
        val attempt = PendingAttempt(baseUrl, nowMs)
        synchronized(lock) {
            pendingAttempt.set(attempt)
            // commit = true 确保拉起浏览器前同步落盘，防止进程立即被系统回收丢失状态。
            prefs(context).edit(commit = true) {
                putString(KEY_BASE_URL, baseUrl)
                putLong(KEY_STARTED_AT_MS, nowMs)
            }
        }
    }

    /** 仅内存版（供纯 JVM 测试使用）；生产路径必须调用带 [Context] 的重载。 */
    fun markStarted(baseUrl: String, nowMs: Long = System.currentTimeMillis()) {
        if (baseUrl.isBlank()) return
        synchronized(lock) {
            pendingAttempt.set(PendingAttempt(baseUrl, nowMs))
        }
    }

    fun clearPendingAttempt(context: Context) {
        synchronized(lock) {
            pendingAttempt.set(null)
            clearPersistedAttempt(context)
        }
    }

    /** 仅内存版（供纯 JVM 测试使用）；生产路径必须调用带 [Context] 的重载。 */
    fun clearPendingAttempt() {
        synchronized(lock) {
            pendingAttempt.set(null)
        }
    }

    fun emit(
        context: Context,
        code: String,
        currentBaseUrl: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (code.isBlank()) return false
        synchronized(lock) {
            val attempt = pendingAttempt.get() ?: readPersistedAttempt(context) ?: return false
            val age = nowMs - attempt.startedAtMs
            if (attempt.baseUrl != currentBaseUrl || age < 0L || age > ATTEMPT_TTL_MS) return false
            // 持锁原子清除内存与持久化记录，确保进程重建与并发 emit 下同一 pendingAttempt 只能成功一次。
            pendingAttempt.set(null)
            clearPersistedAttempt(context)
            _pendingCode.value = code
            return true
        }
    }

    /** 仅内存版（供纯 JVM 测试使用）；生产路径必须调用带 [Context] 的重载。 */
    fun emit(
        code: String,
        currentBaseUrl: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (code.isBlank()) return false
        synchronized(lock) {
            val attempt = pendingAttempt.get() ?: return false
            val age = nowMs - attempt.startedAtMs
            if (attempt.baseUrl != currentBaseUrl || age < 0L || age > ATTEMPT_TTL_MS) return false
            pendingAttempt.set(null)
            _pendingCode.value = code
            return true
        }
    }

    fun consume(code: String): Boolean = _pendingCode.compareAndSet(code, null)

    fun clear(context: Context) {
        synchronized(lock) {
            pendingAttempt.set(null)
            clearPersistedAttempt(context)
            _pendingCode.value = null
        }
    }

    /** 仅内存版（供纯 JVM 测试使用）；生产路径必须调用带 [Context] 的重载。 */
    fun clear() {
        synchronized(lock) {
            pendingAttempt.set(null)
            _pendingCode.value = null
        }
    }

    /** 测试专用：模拟系统回收进程（仅清空内存缓存与一次性 code，保留 SharedPreferences）。 */
    @VisibleForTesting
    internal fun simulateProcessRestartForTest() {
        synchronized(lock) {
            pendingAttempt.set(null)
            _pendingCode.value = null
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun readPersistedAttempt(context: Context): PendingAttempt? {
        val prefs = prefs(context)
        if (!prefs.contains(KEY_BASE_URL) || !prefs.contains(KEY_STARTED_AT_MS)) return null
        val baseUrl = prefs.getString(KEY_BASE_URL, null) ?: return null
        if (baseUrl.isBlank()) return null
        val startedAtMs = prefs.getLong(KEY_STARTED_AT_MS, 0L)
        return PendingAttempt(baseUrl, startedAtMs)
    }

    private fun clearPersistedAttempt(context: Context) {
        prefs(context).edit(commit = true) {
            remove(KEY_BASE_URL)
            remove(KEY_STARTED_AT_MS)
        }
    }
}
