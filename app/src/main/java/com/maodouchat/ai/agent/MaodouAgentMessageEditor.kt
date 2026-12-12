package com.maodouchat.ai.agent

import android.content.Context
import com.maodouchat.core.model.BallState
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentMessageDeletePolicy
import com.maodouchat.domain.messaging.AgentSessionTitlePolicy

/**
 * AI 单条消息删除。
 *
 * 删除范围由 [AgentMessageDeletePolicy] 决定：删助手消息会连带同轮工具回执，
 * 删回执会连带整段工具行，避免下一问把半轮历史发给模型。
 * 生成中/待审批时拒绝删除，随后把当前会话整体写回本地存储。
 */
object MaodouAgentMessageEditor {

    fun deleteMessage(context: Context, message: AgentChatMessage): Boolean {
        if (busy()) return false
        val messages = MaodouAgentService.messages
        val index = messages.indexOfFirst { it === message }
        if (index < 0) return false
        val removal = AgentMessageDeletePolicy.removalIndices(messages.toList(), index)
        if (removal.isEmpty()) return false
        removal.asReversed().forEach { messages.removeAt(it) }
        persist(context)
        return true
    }

    private fun persist(context: Context) {
        val id = MaodouAgentService.currentSessionId.value ?: return
        val sessions = MaodouAgentService.sessions
        val index = sessions.indexOfFirst { it.id == id }
        if (index < 0) return
        val messages = MaodouAgentService.messages.toList()
        val title = AgentSessionTitlePolicy.deriveTitle(messages, sessions[index].title)
        sessions[index] = sessions[index].copy(
            title = title,
            messages = messages
        )
        LocalAiProviderStore.saveSessions(context, sessions.toList())
    }

    private fun busy(): Boolean =
        MaodouAgentService.ballState.value == BallState.RUNNING ||
            MaodouAgentService.ballState.value == BallState.PENDING_APPROVAL
}
