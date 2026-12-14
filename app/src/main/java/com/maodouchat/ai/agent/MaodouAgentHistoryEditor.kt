package com.maodouchat.ai.agent

import android.content.Context
import com.maodouchat.core.model.BallState
import com.maodouchat.domain.messaging.AgentSessionTitlePolicy

/**
 * 清空当前会话的历史，但保留会话本身。
 *
 * 标题回到默认值（消息已清空，自动标题不再成立）；生成中 / 待审批拒绝，
 * 避免把一轮正在写的回复丢在半途。空会话直接返回 false，调用方按「无消息」处理。
 */
object MaodouAgentHistoryEditor {

    fun clear(context: Context): Boolean {
        if (busy()) return false
        val messages = MaodouAgentService.messages
        if (messages.isEmpty()) return false
        messages.clear()
        val id = MaodouAgentService.currentSessionId.value ?: return true
        val sessions = MaodouAgentService.sessions
        val index = sessions.indexOfFirst { it.id == id }
        if (index >= 0) {
            sessions[index] = sessions[index].copy(
                title = AgentSessionTitlePolicy.DEFAULT_TITLE,
                messages = emptyList()
            )
            LocalAiProviderStore.saveSessions(context, sessions.toList())
        }
        return true
    }

    private fun busy(): Boolean =
        MaodouAgentService.ballState.value == BallState.RUNNING ||
            MaodouAgentService.ballState.value == BallState.PENDING_APPROVAL
}
