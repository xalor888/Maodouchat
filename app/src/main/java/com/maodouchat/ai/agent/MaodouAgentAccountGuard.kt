package com.maodouchat.ai.agent

import com.maodouchat.core.model.BallState
import com.maodouchat.security.BackgroundSessionGate
import com.maodouchat.session.CurrentSession
import java.util.concurrent.atomic.AtomicLong

/**
 * P0-08 账号世代门禁：登出/换号时递增 epoch 并清空进程级 AI 状态；
 * 旧账号的在途轮次在每次工具/回执/事件前复检，不能借用新账号继续执行。
 */
internal class MaodouAgentAccountGuard(
    private val clearScopedState: () -> Unit,
) {
    @Volatile
    private var loadedOwnerUserId: String? = null
    private val epoch = AtomicLong(0L)

    fun begin() {
        val ownerUserId = CurrentSession.ownerUserId()
        if (loadedOwnerUserId != null && loadedOwnerUserId != ownerUserId) reset()
        loadedOwnerUserId = ownerUserId
    }

    fun capture(): Gate = Gate(CurrentSession.ownerUserId(), epoch.get())

    fun reset() {
        epoch.incrementAndGet()
        loadedOwnerUserId = null
        clearScopedState()
    }

    inner class Gate(private val expectedOwnerUserId: String, private val capturedEpoch: Long) {
        /**
         * 没有会话 owner 的本地落盘（测试/登录前）不按 userId 拦，只受 epoch 约束；
         * 有 owner 时仍必须与实时会话一致。
         */
        fun mayContinue(): Boolean =
            capturedEpoch == epoch.get() &&
                (expectedOwnerUserId.isBlank() || BackgroundSessionGate.mayContinue(expectedOwnerUserId))
    }
}

/** 换号时清空进程级 AI 状态；只由 [MaodouAgentAccountGuard.reset] 调用。 */
internal fun MaodouAgentService.clearScopedStateForAccountChange() {
    turnJob?.cancel()
    turnJob = null
    lastUserText = ""
    retryState.clear()
    sessions.clear()
    messages.clear()
    currentSessionId.value = null
    pendingApproval.value = null
    expiredApprovalNotice.value = false
    errorMessage.value = null
    errorRetryable.value = false
    streamingBuffer.clear()
    resetSessionScopedState()
    ballState.value = BallState.IDLE
    persistence.reset()
}
