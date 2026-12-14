package com.maodouchat.ai.agent

import android.content.Context
import com.maodouchat.core.model.BallState

/**
 * 删除一个 AI 会话（本机）。
 *
 * 和 `MaodouAgentService` 解耦：只消费它公开的会话状态，持久化与级联交给
 * `LocalAiProviderStore.deleteSession`（会话行 + 审计行同一事务）。
 * 生成中或等待审批时拒绝删除，避免把进行中的一轮丢掉。
 */
object MaodouAgentSessionDeletion {

    fun deleteSession(context: Context, id: String): Boolean {
        if (busy()) return false
        val sessions = MaodouAgentService.sessions
        val index = sessions.indexOfFirst { it.id == id }
        if (index < 0) return false
        if (!LocalAiProviderStore.deleteSession(context, id)) return false

        val wasCurrent = MaodouAgentService.currentSessionId.value == id
        sessions.removeAt(index)
        if (wasCurrent) {
            val next = sessions.lastOrNull()
            if (next == null) MaodouAgentService.newSession(context) else MaodouAgentService.switchSession(context, next.id)
        }
        return true
    }

    internal fun busy(): Boolean =
        MaodouAgentService.ballState.value == BallState.RUNNING ||
            MaodouAgentService.ballState.value == BallState.PENDING_APPROVAL
}
