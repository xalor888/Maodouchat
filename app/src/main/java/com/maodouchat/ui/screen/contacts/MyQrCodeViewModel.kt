package com.maodouchat.ui.screen.contacts

import com.maodouchat.domain.contacts.MyQrCodeDecision
import com.maodouchat.domain.contacts.MyQrCodeLoadPolicy
import com.maodouchat.domain.contacts.RejectReason
import com.maodouchat.util.RuntimeFlags
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.maodouchat.R
import com.maodouchat.util.QrCodeGenerator
import com.maodouchat.core.model.UserFacingErrorPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.maodouchat.data.repository.UserNetworkRepository

class MyQrCodeViewModel(application: Application) : AndroidViewModel(application) {
    // 2026-12-05：装配改走非 ui 的 AppRepositories.users——ui 层不再自己取 AppDatabase。
    // 旧写法 `AppDatabase.getInstance(application)` 绕开了 `database.`/`MaodouchatApp` 两份棘轮
    // （符号里既没有 `database.` 也没有应用类名），等于一条看不见的 UI 直连持久层通道。
    private val userRepo = com.maodouchat.data.repository.AppRepositories.users

    private val _uiState = MutableStateFlow(MyQrCodeUiState())
    val uiState: StateFlow<MyQrCodeUiState> = _uiState.asStateFlow()

    init { reload() }

    fun reload() {
        load()
    }

    private fun load() {
        viewModelScope.launch {
            try {
                // 「有没有会话」与「当前是谁」都是会话态：读会话层，不读凭据存储（G332）。
                val token0 = com.maodouchat.session.CurrentSession.snapshot().token.orEmpty()
                val userId0 = com.maodouchat.session.CurrentSession.ownerUserId()
                // G72：加载判定下沉到纯策略（可单测），这里只编排副作用。
                val precheck = MyQrCodeLoadPolicy.plan(
                    qrEnabled = RuntimeFlags.isEnabled(getApplication(), RuntimeFlags.QR_CODE),
                    token = token0,
                    userId = userId0,
                    local = null,
                    remote = null,
                )
                if (precheck is MyQrCodeDecision.Reject) {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = when (precheck.reason) {
                                RejectReason.DISABLED ->
                                    getApplication<Application>().getString(R.string.qr_code_disabled)
                                RejectReason.NO_SESSION ->
                                    getApplication<Application>().getString(R.string.error_session_expired)
                            },
                        )
                    }
                    return@launch
                }
                _uiState.update { it.copy(isLoading = true, errorMessage = null) }
                val token = token0
                val userId = userId0
                val local = if (userId.isNotBlank()) userRepo.getUserById(userId) else null
                var name = local?.name.orEmpty()
                var avatar = local?.avatar
                if (token.isNotBlank() && userId.isNotBlank()) {
                    if (com.maodouchat.security.BackgroundSessionGate.mayContinue(
                        expectedUserId = userId,
                    )
                    ) {
                        UserNetworkRepository().currentUser().onSuccess { me ->
                            if (!com.maodouchat.security.BackgroundSessionGate.mayContinue(
                                expectedUserId = userId,
                            )
                            ) {
                                return@onSuccess
                            }
                            name = me.name
                            avatar = me.avatar
                            _uiState.update { it.copy(userName = me.name, userId = me.id, userAvatar = me.avatar) }
                        }
                    }
                }
                if (_uiState.value.userId.isBlank() && userId.isNotBlank()) {
                    _uiState.update { it.copy(userId = userId) }
                }
                if (_uiState.value.userName.isBlank() && name.isNotBlank()) {
                    _uiState.update { it.copy(userName = name, userAvatar = avatar) }
                }
                val targetUserId = _uiState.value.userId.ifBlank { userId }
                if (targetUserId.isNotBlank()) {
                    val bmp = withContext(Dispatchers.Default) {
                        QrCodeGenerator.generateBitmap(QrCodeGenerator.encodeUserQrPayload(targetUserId), 600)
                    }
                    val outcome = finalizeQrCode(bmp)
                    _uiState.update {
                        it.copy(
                            qrBitmap = outcome.bitmap,
                            isLoading = false,
                            errorMessage = if (outcome.success) {
                                null
                            } else {
                                getApplication<Application>().getString(R.string.contacts_qr_generation_failed)
                            },
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = getApplication<Application>().getString(R.string.error_session_expired)
                        )
                    }
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                _uiState.update { it.copy(isLoading = false) }
                throw error
            } catch (error: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = UserFacingErrorPolicy.resolve(
                            error = error,
                            fallback = getApplication<Application>().getString(R.string.contacts_qr_generation_failed)
                        )
                    )
                }
            }
        }
    }
}
