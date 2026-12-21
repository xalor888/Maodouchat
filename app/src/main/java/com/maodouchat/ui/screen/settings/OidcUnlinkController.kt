package com.maodouchat.ui.screen.settings

import com.maodouchat.core.model.ApiException
import com.maodouchat.data.repository.AuthNetworkRepository
import com.maodouchat.session.CurrentSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class OidcUnlinkMessage {
    UNLINKED,
    NOT_LINKED,
    LAST_LOGIN_METHOD,
    FAILED,
}

internal data class OidcUnlinkUiState(
    val oidcEnabled: Boolean = false,
    val statusLoaded: Boolean = false,
    val showConfirmDialog: Boolean = false,
    val isWorking: Boolean = false,
)

internal sealed interface OidcUnlinkOutcome {
    data object Ignored : OidcUnlinkOutcome
    data class Completed(val message: OidcUnlinkMessage) : OidcUnlinkOutcome
}

/**
 * 纯 Kotlin OIDC 解绑编排器（便于 JVM 单测覆盖状态隐藏、确认流程、409/失败映射与防重入）。
 */
internal class OidcUnlinkController(
    private val repository: AuthNetworkRepository = AuthNetworkRepository(),
    private val tokenProvider: () -> String = { CurrentSession.snapshot().token.orEmpty() },
) {
    private val _state = MutableStateFlow(OidcUnlinkUiState())
    val state: StateFlow<OidcUnlinkUiState> = _state.asStateFlow()

    suspend fun loadStatus(): Boolean {
        val enabled = try {
            repository.getOidcStatus().getOrNull()?.enabled == true
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            false
        }
        _state.value = _state.value.copy(
            oidcEnabled = enabled,
            statusLoaded = true,
            showConfirmDialog = if (enabled) _state.value.showConfirmDialog else false,
        )
        return enabled
    }

    fun requestUnlink() {
        val current = _state.value
        if (!current.oidcEnabled || current.isWorking) return
        _state.value = current.copy(showConfirmDialog = true)
    }

    fun dismissDialog() {
        if (_state.value.isWorking) return
        _state.value = _state.value.copy(showConfirmDialog = false)
    }

    suspend fun confirmUnlink(provider: String = DEFAULT_PROVIDER): OidcUnlinkOutcome {
        val current = _state.value
        if (!current.oidcEnabled || current.isWorking) return OidcUnlinkOutcome.Ignored
        val token = tokenProvider().trim()
        if (token.isEmpty()) {
            _state.value = current.copy(showConfirmDialog = false, isWorking = false)
            return OidcUnlinkOutcome.Completed(OidcUnlinkMessage.FAILED)
        }
        _state.value = current.copy(showConfirmDialog = false, isWorking = true)
        return try {
            val message = repository.unlinkOidc(token = token, provider = provider).fold(
                onSuccess = { response ->
                    when {
                        !response.ok -> OidcUnlinkMessage.FAILED
                        response.unlinked -> OidcUnlinkMessage.UNLINKED
                        else -> OidcUnlinkMessage.NOT_LINKED
                    }
                },
                onFailure = { error -> mapError(error) },
            )
            OidcUnlinkOutcome.Completed(message)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            OidcUnlinkOutcome.Completed(mapError(error))
        } finally {
            _state.value = _state.value.copy(isWorking = false)
        }
    }

    companion object {
        internal const val DEFAULT_PROVIDER = "oidc"
        internal const val ERROR_LAST_LOGIN_METHOD = "OIDC_LAST_LOGIN_METHOD"

        internal fun mapError(error: Throwable?): OidcUnlinkMessage {
            val api = error as? ApiException
            if (api != null && api.statusCode == 409 && api.serverCode == ERROR_LAST_LOGIN_METHOD) {
                return OidcUnlinkMessage.LAST_LOGIN_METHOD
            }
            return OidcUnlinkMessage.FAILED
        }
    }
}
