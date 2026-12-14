package com.maodouchat.security.totp

import com.maodouchat.domain.messaging.TotpActionPolicy
import com.maodouchat.domain.messaging.TotpCodeStatus
import com.maodouchat.domain.messaging.TotpState
import com.maodouchat.network.ApiService
import com.maodouchat.session.CurrentSession
import kotlinx.coroutines.flow.StateFlow

sealed interface TotpDisableResult {
    data object Disabled : TotpDisableResult
    data object CodeRequired : TotpDisableResult
    data object SensitiveActionDenied : TotpDisableResult
    data class Failed(val error: Throwable) : TotpDisableResult
}

/**
 * TOTP 设置页的唯一动作入口：所有网络状态都收敛到 [TotpCoordinator]。
 *
 * `disable` 固定顺序为「校验 6 位码 → 敏感操作二次验证 → 调 coordinator.disable」，
 * 短码或门禁拒绝都不会触达网络；UI 只提供确认回调，不再自行决定跳过门禁。
 */
class TotpSettingsController(
    private val coordinator: TotpCoordinator,
    private val tokenProvider: () -> String = { CurrentSession.snapshot().token.orEmpty() },
) {
    val state: StateFlow<TotpState> = coordinator.state

    suspend fun loadStatus(): Result<Boolean> = coordinator.loadStatus(tokenProvider())

    suspend fun startSetup(): Result<TotpState.SetupReady> = coordinator.startSetup(tokenProvider())

    suspend fun confirmSetup(code: String): Result<List<String>> =
        withCompleteCode(code) { normalized -> coordinator.confirmSetup(tokenProvider(), normalized) }

    suspend fun regenerateCodes(code: String): Result<List<String>> =
        withCompleteCode(code) { normalized -> coordinator.regenerateCodes(tokenProvider(), normalized) }

    suspend fun disable(
        code: String,
        confirmSensitiveAction: suspend () -> Boolean,
    ): TotpDisableResult {
        if (TotpActionPolicy.codeStatus(code) != TotpCodeStatus.COMPLETE) {
            return TotpDisableResult.CodeRequired
        }
        if (!confirmSensitiveAction()) {
            return TotpDisableResult.SensitiveActionDenied
        }
        return coordinator.disable(tokenProvider(), TotpActionPolicy.normalizeCode(code)).fold(
            onSuccess = { TotpDisableResult.Disabled },
            onFailure = { TotpDisableResult.Failed(it) },
        )
    }

    private suspend fun <T> withCompleteCode(
        code: String,
        block: suspend (String) -> Result<T>,
    ): Result<T> {
        if (TotpActionPolicy.codeStatus(code) != TotpCodeStatus.COMPLETE) {
            return Result.failure(IllegalArgumentException("totp_code_incomplete"))
        }
        return block(TotpActionPolicy.normalizeCode(code))
    }

    companion object {
        /** UI 侧工厂：避免 settings 包直接触 ApiService（frozenUiApiCallers 门禁）。 */
        fun create(): TotpSettingsController =
            TotpSettingsController(TotpCoordinator(ApiService))
    }
}
