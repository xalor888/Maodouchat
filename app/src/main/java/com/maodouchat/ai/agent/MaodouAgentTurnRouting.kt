package com.maodouchat.ai.agent

import androidx.compose.runtime.snapshots.SnapshotStateList
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentSession
import com.maodouchat.domain.messaging.AgentSessionTitlePolicy

/**
 * 一轮事件只回填发起它的会话：用户中途切走时，消息追加进旧会话的列表，
 * 不写进当前可见的新会话。快照与写盘也都按这个 id 取，不看 `currentSessionId`。
 */
internal class MaodouAgentTurnRouting(
    private val sessions: SnapshotStateList<AgentSession>,
    private val messages: SnapshotStateList<AgentChatMessage>,
    private val currentSessionId: () -> String?,
) {
    fun append(turnSessionId: String?, message: AgentChatMessage) {
        if (turnSessionId == null || currentSessionId() == turnSessionId) {
            messages.add(message)
            return
        }
        val index = sessions.indexOfFirst { it.id == turnSessionId }
        if (index < 0) return
        val updated = sessions[index].messages + message
        sessions[index] = sessions[index].copy(
            title = AgentSessionTitlePolicy.deriveTitle(updated, sessions[index].title),
            messages = updated,
        )
    }

    /**
     * 在发起轮次的会话上做一次「成对写入」（assistant(tool_calls) + tool 结果）。
     *
     * [block] 拿到的可变列表就是目标会话的正文；返回 true 表示确有变化，才回写并随
     * 调用方落盘。切到别的会话后事件仍写回旧会话，不污染当前可见列表。
     */
    fun edit(turnSessionId: String?, block: (MutableList<AgentChatMessage>) -> Boolean): Boolean {
        if (turnSessionId == null || currentSessionId() == turnSessionId) {
            return block(messages)
        }
        val index = sessions.indexOfFirst { it.id == turnSessionId }
        if (index < 0) return false
        val updated = sessions[index].messages.toMutableList()
        val changed = block(updated)
        if (!changed) return false
        sessions[index] = sessions[index].copy(
            title = AgentSessionTitlePolicy.deriveTitle(updated, sessions[index].title),
            messages = updated.toList(),
        )
        return true
    }

    /** 按会话 id 拍快照；该会话不是当前打开的那个时，读它自己的 messages。 */
    fun snapshot(sessionId: String): AgentSession? {
        val index = sessions.indexOfFirst { it.id == sessionId }
        if (index < 0) return null
        val messagesSnapshot =
            if (currentSessionId() == sessionId) messages.toList() else sessions[index].messages
        val title = AgentSessionTitlePolicy.deriveTitle(messagesSnapshot, sessions[index].title)
        val updated = sessions[index].copy(title = title, messages = messagesSnapshot)
        sessions[index] = updated
        return updated
    }
}
