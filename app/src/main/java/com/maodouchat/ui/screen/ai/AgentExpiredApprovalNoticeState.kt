package com.maodouchat.ui.screen.ai

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.maodouchat.ai.agent.MaodouAgentService

/** 过期提示的界面持有量：本会话首次恢复时显示一次，消费后不再弹。 */
internal class ExpiredApprovalNoticeState(
    initialVisible: Boolean,
    private val onDismiss: () -> Unit,
) {
    var visible by mutableStateOf(initialVisible)
        private set

    fun show() {
        visible = true
    }

    fun dismiss() {
        if (!visible) return
        visible = false
        onDismiss()
    }
}

/**
 * 恢复路径把 `expiredApprovalNotice` 置 true 后，这里接住并立即清空服务层状态，
 * 由组件自己保留「已看过」直到用户点「知道了」；切会话时随 sessionId 重置。
 */
@Composable
internal fun rememberExpiredApprovalNotice(): ExpiredApprovalNoticeState {
    val sessionId = MaodouAgentService.currentSessionId.value
    var state by remember(sessionId) {
        mutableStateOf(
            ExpiredApprovalNoticeState(
                initialVisible = MaodouAgentService.expiredApprovalNotice.value,
                onDismiss = { MaodouAgentService.dismissExpiredApprovalNotice() },
            )
        )
    }
    LaunchedEffect(sessionId, MaodouAgentService.expiredApprovalNotice.value) {
        if (MaodouAgentService.expiredApprovalNotice.value) {
            state.show()
            MaodouAgentService.dismissExpiredApprovalNotice()
        }
    }
    return state
}
