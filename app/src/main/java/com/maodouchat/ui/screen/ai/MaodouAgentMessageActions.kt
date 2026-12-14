package com.maodouchat.ui.screen.ai

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.maodouchat.ai.agent.MaodouAgentService
import com.maodouchat.ai.agent.MaodouAgentTurnEditor
import com.maodouchat.core.model.BallState
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentQuoteContextPolicy

/**
 * 消息操作的界面状态：引用谁、正在编辑谁、发送时走普通提问还是编辑重发。
 *
 * 用单例而不是把 6 个回调从 Screen 逐层穿到气泡：Screen 在热点棘轮里只剩 76 行，
 * 气泡/输入条都已在同一进程只服务这一个 AI 会话，状态放这里不会串会话。
 */
internal object AgentMessageActions {
    var quoted by mutableStateOf<AgentChatMessage?>(null)
        private set
    var editing by mutableStateOf<AgentChatMessage?>(null)
        private set

    val busy: Boolean
        get() = MaodouAgentService.ballState.value == BallState.RUNNING ||
            MaodouAgentService.ballState.value == BallState.PENDING_APPROVAL

    fun quote(message: AgentChatMessage) {
        editing = null
        quoted = message
    }

    fun editResend(message: AgentChatMessage) {
        quoted = null
        editing = message
    }

    fun regenerate(context: Context, message: AgentChatMessage): Boolean =
        !busy && MaodouAgentTurnEditor.regenerate(context, message)

    fun clearQuote() {
        quoted = null
    }

    fun cancelEditing() {
        editing = null
    }

    fun submit(context: Context, text: String): Boolean {
        val target = editing
        if (target != null) {
            val ok = !busy && MaodouAgentTurnEditor.editAndResend(context, target, text)
            if (ok) editing = null
            return ok
        }
        MaodouAgentService.send(context, AgentQuoteContextPolicy.compose(text, quoted))
        quoted = null
        return true
    }

    /** 测试用：清空引用/编辑态，避免用例之间互相污染。 */
    fun resetForTest() {
        quoted = null
        editing = null
    }
}
