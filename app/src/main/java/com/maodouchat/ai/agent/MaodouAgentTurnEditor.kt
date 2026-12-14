package com.maodouchat.ai.agent

import android.content.Context
import com.maodouchat.core.model.BallState
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentRewritePlan
import com.maodouchat.domain.messaging.AgentSessionTitlePolicy
import com.maodouchat.domain.messaging.AgentTurnRewritePolicy

/**
 * 重新生成与编辑后重发：先把从目标轮开始的历史整个截掉，再用原句（或改后的句子）重问。
 *
 * 截断必须删到末尾，工具回执与后续轮次一起带走，避免下一问把半轮历史发给模型。
 * 生成中 / 待审批时一律拒绝，`MaodouAgentService` 本身不做这层保护。
 */
object MaodouAgentTurnEditor {

    fun regenerate(context: Context, message: AgentChatMessage): Boolean =
        rewrite(context, AgentTurnRewritePolicy.regeneratePlan(MaodouAgentService.messages.toList(), indexOf(message)))

    fun editAndResend(context: Context, message: AgentChatMessage, newText: String): Boolean =
        rewrite(context, AgentTurnRewritePolicy.editPlan(MaodouAgentService.messages.toList(), indexOf(message), newText))

    private fun rewrite(context: Context, plan: AgentRewritePlan?): Boolean {
        if (plan == null) return false
        if (busy()) return false
        val messages = MaodouAgentService.messages
        if (plan.dropFromIndex !in messages.indices) return false
        while (messages.size > plan.dropFromIndex) {
            messages.removeAt(messages.size - 1)
        }
        persist(context)
        MaodouAgentService.send(context, plan.userText)
        return true
    }

    private fun indexOf(message: AgentChatMessage): Int =
        MaodouAgentService.messages.indexOfFirst { it === message }

    private fun persist(context: Context) {
        val id = MaodouAgentService.currentSessionId.value ?: return
        val sessions = MaodouAgentService.sessions
        val index = sessions.indexOfFirst { it.id == id }
        if (index < 0) return
        val messages = MaodouAgentService.messages.toList()
        val title = AgentSessionTitlePolicy.deriveTitle(messages, sessions[index].title)
        sessions[index] = sessions[index].copy(title = title, messages = messages)
        LocalAiProviderStore.saveSessions(context, sessions.toList())
    }

    private fun busy(): Boolean =
        MaodouAgentService.ballState.value == BallState.RUNNING ||
            MaodouAgentService.ballState.value == BallState.PENDING_APPROVAL
}
