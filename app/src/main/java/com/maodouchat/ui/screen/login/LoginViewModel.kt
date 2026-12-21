package com.maodouchat.ui.screen.login

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.maodouchat.domain.messaging.LoginUiState
import com.maodouchat.data.repository.AuthNetworkRepository
import com.maodouchat.domain.messaging.LoginSubmitValidationPolicy
import com.maodouchat.domain.messaging.LoginValidationFailure
import com.maodouchat.R
import com.maodouchat.login.LoginAccess
import com.maodouchat.login.OidcCallbackBus
import com.maodouchat.login.loginPostAuthInitializer
import com.maodouchat.network.ApiConfig
import com.maodouchat.network.TokenManager
import com.maodouchat.core.model.AuthResponse
import com.maodouchat.core.model.toUserFacingMessage
import com.maodouchat.core.model.UserFacingErrorPolicy
import com.maodouchat.core.session.LogoutStorePolicy
import com.maodouchat.core.session.Reason
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LoginViewModel(application: Application) : AndroidViewModel(application) {

    internal val tokenManager = TokenManager.getInstance(application)
    internal fun text(id: Int): String = getApplication<Application>().getString(id)

    // Patterns 校验（此前 contains("@") 让 "a@" 之类通过，错误信息不明确）
    private fun isValidEmail(email: String): Boolean =
        android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()

    private fun failureMessage(failure: LoginValidationFailure): Int = when (failure) {
        LoginValidationFailure.EmailBlank -> R.string.error_enter_email
        LoginValidationFailure.EmailInvalid -> R.string.error_invalid_email
        LoginValidationFailure.PasswordBlank -> R.string.error_enter_password
        LoginValidationFailure.PasswordTooShort -> R.string.error_password_min_length
        LoginValidationFailure.CodeNotSent -> R.string.login_require_code_first
        LoginValidationFailure.NameBlank -> R.string.error_enter_username
        LoginValidationFailure.PasswordConfirmMismatch -> R.string.login_password_confirm_mismatch
        LoginValidationFailure.CodeBlank -> R.string.error_enter_verification_code
    }

    internal val _uiState = MutableStateFlow(LoginUiState())
    val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()
    private val oidcController = LoginOidcController(AuthNetworkRepository())
    private var logoutJob: kotlinx.coroutines.Job? = null

    init {
        if (tokenManager.isLoggedIn()) {
            viewModelScope.launch { restoreSession() }
        }
    }

    /**
     * 服务端错误 → 当前语言文案。
     *
     * 服务端限流/验证码错误等只回中文 message，登录失败也刻意不区分「账号不存在」与
     * 「密码错误」。分类逻辑在 [AuthErrorPolicy]；不认识的错误才回退服务端原文。
     */
    private fun serverErrorMessage(error: Throwable): String? =
        when (AuthErrorPolicy.classify(error)) {
            AuthFailureKind.RATE_LIMITED -> text(R.string.login_error_rate_limited)
            AuthFailureKind.INVALID_CREDENTIALS -> text(R.string.login_error_invalid_credentials)
            AuthFailureKind.ACCOUNT_LOCKED -> text(R.string.login_error_account_locked)
            AuthFailureKind.VERIFICATION_CODE_INVALID -> text(R.string.login_error_code_invalid)
            AuthFailureKind.EMAIL_REGISTERED -> text(R.string.login_error_email_registered)
            AuthFailureKind.PASSWORD_TOO_SHORT -> text(R.string.error_password_min_length_8)
            AuthFailureKind.EMAIL_INVALID -> text(R.string.error_invalid_email)
            AuthFailureKind.EMAIL_DOMAIN_BLOCKED -> text(R.string.login_error_domain_blocked)
            AuthFailureKind.TOTP_REQUIRED -> text(R.string.login_totp_required)
            AuthFailureKind.TOTP_INVALID -> text(R.string.login_totp_invalid)
            AuthFailureKind.MAINTENANCE -> text(R.string.login_error_maintenance)
            null -> null
        }

    private fun userFacingError(error: Throwable, fallback: String): String =
        serverErrorMessage(error) ?: UserFacingErrorPolicy.sanitizeDisplayedCopy(
            error.toUserFacingMessage(
                networkMessage = text(R.string.error_network),
                timeoutMessage = text(R.string.error_timeout),
                invalidResponseMessage = text(R.string.error_invalid_response),
                fallbackMessage = fallback,
            ),
            fallback,
        )

    internal var countdownJob: Job? = null

    /**
     * 发送验证码 — 立即标记 isCodeSending 避免连点
     * 注册 tab → purpose=register；找回密码 tab → purpose=reset
     */
    fun sendVerificationCode() {
        val email = _uiState.value.email
        // 改用 Patterns 校验（此前 contains("@") 让 "a@" 之类通过，错误信息不明确）
        if (LoginSubmitValidationPolicy.validateEmail(email, ::isValidEmail) != null) {
            _uiState.update { it.copy(errorMessage = text(R.string.error_invalid_email)) }
            return
        }
        // 同步设置 isCodeSending 防连点
        if (_uiState.value.isCodeSending || _uiState.value.codeCountdown > 0) return
        _uiState.update { it.copy(isCodeSending = true, errorMessage = null, infoMessage = null) }
        val purpose = if (_uiState.value.selectedTab == 2) "reset" else "register"

        viewModelScope.launch {
            try {
                val result = AuthNetworkRepository().sendVerificationCode(email, purpose)
                result.fold(
                    onSuccess = {
                        _uiState.update { it.copy(isCodeSending = false, codeSent = true, codeCountdown = 60) }
                        // 倒计时协程可取消
                        countdownJob?.cancel()
                        countdownJob = launch {
                            for (i in 60 downTo 1) {
                                if (!isActive) return@launch
                                _uiState.update { it.copy(codeCountdown = i) }
                                kotlinx.coroutines.delay(1000)
                            }
                            _uiState.update { it.copy(codeCountdown = 0) }
                        }
                    },
                    onFailure = { error ->
                        _uiState.update {
                            it.copy(
                                isCodeSending = false,
                                errorMessage = userFacingError(error, text(R.string.error_send_code_failed)),
                            )
                        }
                    }
                )
            } catch (error: kotlinx.coroutines.CancellationException) {
                _uiState.update { it.copy(isCodeSending = false) }
                throw error
            } catch (error: Exception) {
                // 回退：未预期异常（如 IOException、NPE）也会重置 isCodeSending，避免 spinner 永久卡住
                _uiState.update {
                    it.copy(
                        isCodeSending = false,
                        errorMessage = userFacingError(error, text(R.string.error_send_code_failed)),
                    )
                }
            }
        }
    }

    /**
     * 提交（登录 / 注册 / 重置密码）
     */
    fun submit() {
        val state = _uiState.value
        if (state.isLoading) return

        LoginSubmitValidationPolicy.validateEmail(state.email, ::isValidEmail)?.let { failure ->
            _uiState.update { it.copy(errorMessage = text(failureMessage(failure))) }
            return
        }
        // 注册/重置密码走服务端新口令下限 8 位；登录保持 6 位以兼容历史账号。
        // 此前客户端只查 6 位，6–7 位密码提交后才被服务端以「参数无效」拒绝。
        if (state.selectedTab != 0 && state.password.isNotEmpty() && state.password.length < 8) {
            _uiState.update { it.copy(errorMessage = text(R.string.error_password_min_length_8)) }
            return
        }

        // 校验链在 LoginSubmitValidationPolicy（按序短路）；文案映射见 failureMessage。
        LoginSubmitValidationPolicy.validate(state, ::isValidEmail)?.let { failure ->
            _uiState.update { it.copy(errorMessage = text(failureMessage(failure))) }
            return
        }

        // 同步置位 isLoading，确保入口守卫 `if (state.isLoading) return` 在同帧连点下也生效
        _uiState.update { it.copy(isLoading = true, errorMessage = null, infoMessage = null) }

        if (state.selectedTab == 2) {
            viewModelScope.launch {
                _uiState.update { it.copy(errorMessage = null, infoMessage = null) }
                try {
                    AuthNetworkRepository().resetPassword(state.email, state.code, state.password).fold(
                        onSuccess = {
                            // 旧验证码倒计时协程仍在跑的话，切回找回页会看到上一轮的秒数。
                            countdownJob?.cancel()
                            countdownJob = null
                            _uiState.update {
                                it.copy(
                                    isLoading = false,
                                    selectedTab = 0,
                                    code = "",
                                    password = "",
                                    passwordConfirm = "",
                                    totpCode = "",
                                    requiresTotp = false,
                                    codeSent = false,
                                    codeCountdown = 0,
                                    infoMessage = text(R.string.login_reset_success),
                                    errorMessage = null
                                )
                            }
                        },
                        onFailure = { error ->
                            _uiState.update {
                                it.copy(
                                    isLoading = false,
                                    errorMessage = userFacingError(error, text(R.string.error_operation_failed)),
                                )
                            }
                        }
                    )
                } catch (error: kotlinx.coroutines.CancellationException) {
                    _uiState.update { it.copy(isLoading = false) }
                    throw error
                } catch (error: Exception) {
                    // 回退：未预期异常也会重置 isLoading，避免 spinner 永久卡住
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = userFacingError(error, text(R.string.error_operation_failed)),
                        )
                    }
                }
            }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(errorMessage = null, infoMessage = null) }
            try {
                val result = if (state.selectedTab == 0) {
                    AuthNetworkRepository().login(state.email, state.password, state.totpCode)
                } else {
                    AuthNetworkRepository().register(state.name, state.email, state.password, state.code)
                }

                result.fold(
                    onSuccess = { auth ->
                        completeAuthSession(auth = auth, totpCodeEntered = state.totpCode.isNotBlank())
                    },
                    onFailure = { error ->
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                errorMessage = userFacingError(error, text(R.string.error_operation_failed)),
                            )
                        }
                    }
                )
            } catch (error: kotlinx.coroutines.CancellationException) {
                // Clear spinner always; session may or may not have been persisted depending on cancel point.
                _uiState.update { it.copy(isLoading = false) }
                throw error
            } catch (error: Exception) {
                // 回退：未预期异常也会重置 isLoading，避免 spinner 永久卡住
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = userFacingError(error, text(R.string.error_operation_failed)),
                    )
                }
            }
        }
    }

    /** 查询当前服务器是否启用 OIDC 登录；切换服务器后可再次调用。 */
    fun refreshOidcStatus() {
        val requestedBaseUrl = ApiConfig.BASE_URL
        // 切服后旧服务器的 enabled 状态立即作废，避免请求完成前还显示第三方登录按钮。
        _uiState.update { it.copy(oidcEnabled = false) }
        viewModelScope.launch {
            val enabled = oidcController.fetchEnabled()
            if (ApiConfig.BASE_URL == requestedBaseUrl) {
                _uiState.update { it.copy(oidcEnabled = enabled) }
            }
        }
    }

    /** 发起 OIDC 授权流程，成功后通过 [onLaunchUrl] 打开系统浏览器。 */
    fun startOidcLogin(onLaunchUrl: (String) -> Unit) {
        val state = _uiState.value
        if (state.isLoading || state.oidcLoading || !state.oidcEnabled) return
        _uiState.update { it.copy(oidcLoading = true, errorMessage = null, infoMessage = null) }
        viewModelScope.launch {
            try {
                when (val result = oidcController.start()) {
                    is OidcStartResult.Launch -> {
                        OidcCallbackBus.markStarted(getApplication(), ApiConfig.BASE_URL)
                        _uiState.update { it.copy(oidcLoading = false) }
                        onLaunchUrl(result.authorizationUrl)
                    }
                    is OidcStartResult.Failure -> {
                        val message = result.error?.let {
                            userFacingError(it, text(R.string.login_oidc_failed))
                        } ?: text(R.string.login_oidc_failed)
                        _uiState.update { it.copy(oidcLoading = false, errorMessage = message) }
                    }
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                _uiState.update { it.copy(oidcLoading = false) }
                throw error
            }
        }
    }

    fun onOidcLaunchFailed() {
        OidcCallbackBus.clearPendingAttempt(getApplication())
        _uiState.update {
            it.copy(oidcLoading = false, errorMessage = text(R.string.login_oidc_browser_failed))
        }
    }

    /** 使用深链回调的一次性 `oidc_code` 换取会话并复用密码登录成功后的落盘/初始化路径。 */
    fun exchangeOidcCode(code: String) {
        val state = _uiState.value
        if (state.isLoggedIn || tokenManager.isLoggedIn()) return
        if (state.isLoading || state.oidcLoading) return
        _uiState.update { it.copy(isLoading = true, oidcLoading = true, errorMessage = null, infoMessage = null) }
        viewModelScope.launch {
            try {
                when (val result = oidcController.exchange(code)) {
                    is OidcExchangeResult.Success -> {
                        completeAuthSession(auth = result.auth, totpCodeEntered = false)
                    }
                    is OidcExchangeResult.Failure -> {
                        val message = result.error?.let {
                            userFacingError(it, text(R.string.login_oidc_failed))
                        } ?: text(R.string.login_oidc_failed)
                        _uiState.update {
                            it.copy(isLoading = false, oidcLoading = false, errorMessage = message)
                        }
                    }
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                _uiState.update { it.copy(isLoading = false, oidcLoading = false) }
                throw error
            } catch (error: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        oidcLoading = false,
                        errorMessage = userFacingError(error, text(R.string.login_oidc_failed)),
                    )
                }
            }
        }
    }

    private suspend fun completeAuthSession(auth: AuthResponse, totpCodeEntered: Boolean) {
        if (auth.requiresTotp) {
            // 服务端对「已启用 TOTP 但码错误」也回 requiresTotp（不区分缺码/错码）。
            // 用户这次已经填过码 → 明确提示错误，否则同一句「需要二次验证码」会让人
            // 以为输入没生效。
            _uiState.update {
                it.copy(
                    isLoading = false,
                    oidcLoading = false,
                    requiresTotp = true,
                    errorMessage = text(
                        if (totpCodeEntered) R.string.login_totp_invalid
                        else R.string.login_totp_required
                    ),
                    infoMessage = text(R.string.login_totp_hint)
                )
            }
            return
        }
        if (auth.token.isBlank() || auth.userId.isBlank()) {
            _uiState.update {
                it.copy(isLoading = false, oidcLoading = false, errorMessage = text(R.string.error_operation_failed))
            }
            return
        }
        LoginAccess.secureSessionManager.purgeIfAccountChanged(auth.userId)
        // Token 持久化失败 = 下次冷启动丢失登录态，直接暴露给用户
        // saveAuthSession 内部对 EncryptedSharedPreferences commit()（同步
        // fsync），移到 IO 调度器避免主线程卡顿
        val sessionSaved = withContext(Dispatchers.IO) {
            tokenManager.saveAuthSession(
                token = auth.token,
                refreshToken = auth.refreshToken,
                userId = auth.userId,
                accessTokenExpiresAt = auth.expiresAt,
                refreshTokenExpiresAt = auth.refreshExpiresAt
            )
        }
        if (!sessionSaved) {
            _uiState.update {
                it.copy(isLoading = false, oidcLoading = false, errorMessage = text(R.string.error_session_persist_failed))
            }
            return
        }
        LoginAccess.notificationCenter.refreshAccount()
        // Server upload may retry later, but the account-scoped local store must
        // be ready before navigation can expose any cipher entry point.
        val localCryptoReady = withContext(Dispatchers.IO) {
            var localReady = false
            for (attempt in 0 until 3) {
                try {
                    LoginAccess.signalProtocol.initialize(auth.token, auth.userId)
                } catch (error: kotlinx.coroutines.CancellationException) {
                    throw error
                } catch (error: Exception) {
                    android.util.Log.w("LoginViewModel", "Signal initialize attempt ${attempt + 1} failed", error)
                }
                localReady = LoginAccess.signalProtocol.isLocalStoreReadyFor(auth.userId)
                if (LoginAccess.signalProtocol.isInitializedFor(auth.userId)) break
                if (attempt < 2) kotlinx.coroutines.delay(500L * (attempt + 1))
            }
            if (!localReady) {
                android.util.Log.w("LoginViewModel", "Signal local key restore failed after retries")
            }
            localReady
        }
        if (!localCryptoReady) {
            _uiState.update {
                it.copy(
                    isLoading = false,
                    oidcLoading = false,
                    isLoggedIn = false,
                    errorMessage = text(R.string.security_e2ee_not_ready),
                )
            }
            return
        }
        // Signal 就绪后置位登录成功，后置步骤（推送注册/提醒调度/
        // 附件对账）失败不再吞掉 isLoggedIn，把已生效的会话留在登录页
        _uiState.update { it.copy(isLoading = false, oidcLoading = false, isLoggedIn = true) }
        // isLoggedIn=true 后登录页立刻 popUpTo(LOGIN){inclusive=true}
        // 销毁本 VM，viewModelScope 随之取消。后置初始化统一交给应用级 scope 的
        // 协调器继续跑完（推送注册/保活/AI 提醒/Worker 重排/附件对账/
        // SenderKey 重试），且取消不再被 runCatching 吞成 Log.w。
        loginPostAuthInitializer(getApplication()).start()
    }

    fun logout() {
        // 重入守卫，连点登出/与 NavGraph tokenExpired 并发 purge 只执行一次
        if (logoutJob?.isActive == true) return
        logoutJob = viewModelScope.launch {
            LoginAccess.secureSessionManager.purgeLocalSession(
                destroyEncryptedDatabase = LogoutStorePolicy.destroyEncryptedDatabase(
                    Reason.LOGOUT
                )
            )
            _uiState.update { LoginUiState() }
        }
    }

    override fun onCleared() {
        countdownJob?.cancel()
    }
}
