package com.maodouchat.login

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 进程内一次性 OIDC 回调授权码通道。
 *
 * `NotificationIntentConsumer` 解析 `maodouchat://oidc?oidc_code=...` 后投递；
 * `LoginScreen` 观察并原子 `consume(code)` 后交给 `LoginViewModel.exchangeOidcCode(code)`。
 */
internal object OidcCallbackBus {
    private val _pendingCode = MutableStateFlow<String?>(null)
    val pendingCode: StateFlow<String?> = _pendingCode.asStateFlow()

    fun emit(code: String) {
        if (code.isNotBlank()) {
            _pendingCode.value = code
        }
    }

    fun consume(code: String): Boolean = _pendingCode.compareAndSet(code, null)

    fun clear() {
        _pendingCode.value = null
    }
}
