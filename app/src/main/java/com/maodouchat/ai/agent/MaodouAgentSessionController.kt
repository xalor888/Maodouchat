package com.maodouchat.ai.agent

import android.content.Context
import com.maodouchat.core.model.BallState
import com.maodouchat.domain.messaging.AgentSessionTitlePolicy

/**
 * AI 会话列表的用户操作（新建 / 切换 / 重命名 / 删除）。
 *
 * 为什么单独一层：`MaodouAgentService` 仍被多个未合 PR 改动，本轮不碰它；
 * 这里只操作它公开的会话状态，并把持久化交给 `LocalAiProviderStore`。
 * 会话正在生成或等待审批时一律拒绝切换/删除，避免把进行中的一轮丢掉。
 */
object MaodouAgentSessionController {

    fun newSession(context: Context) {
        MaodouAgentService.newSession(context)
    }

    fun switchSession(context: Context, id: String): Boolean {
        if (busy()) return false
        if (MaodouAgentService.sessions.none { it.id == id }) return false
        MaodouAgentService.switchSession(context, id)
        return true
    }

    fun renameSession(context: Context, id: String, title: String): String? {
        val trimmed = title.trim().take(AgentSessionTitlePolicy.MAX_CUSTOM_TITLE_CHARS)
        if (trimmed.isEmpty()) return null
        val sessions = MaodouAgentService.sessions
        val index = sessions.indexOfFirst { it.id == id }
        if (index < 0) return null
        if (!LocalAiProviderStore.renameSession(context, id, trimmed)) return null
        val session = sessions[index]
        sessions[index] = session.copy(title = trimmed)
        return trimmed
    }

    fun deleteSession(context: Context, id: String): Boolean {
        if (busy()) return false
        val sessions = MaodouAgentService.sessions
        val index = sessions.indexOfFirst { it.id == id }
        if (index < 0) return false
        if (!LocalAiProviderStore.deleteSession(context, id)) return false
        val wasCurrent = MaodouAgentService.currentSessionId.value == id
        sessions.removeAt(index)
        if (wasCurrent) {
            val next = sessions.maxByOrNull { it.updatedAt }
            if (next == null) {
                MaodouAgentService.newSession(context)
            } else {
                MaodouAgentService.switchSession(context, next.id)
            }
        }
        return true
    }

    private fun busy(): Boolean =
        MaodouAgentService.ballState.value == BallState.RUNNING ||
            MaodouAgentService.ballState.value == BallState.PENDING_APPROVAL
}
