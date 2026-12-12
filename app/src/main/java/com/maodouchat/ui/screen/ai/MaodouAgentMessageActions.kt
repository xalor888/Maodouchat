package com.maodouchat.ui.screen.ai

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.maodouchat.ai.agent.MaodouAgentService
import com.maodouchat.ai.agent.MaodouAgentTurnEditor
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentQuoteContextPolicy

/**
 * 消息操作的界面状态：引用谁、正在编辑谁、发送时走普通提问还是编辑重发。
 * 从 MaodouAgentScreen 抽出，屏幕文件保持热点行数棘轮以下。
 */
internal class AgentMessageActionsState(
    val quoted: AgentChatMessage?,
    val editing: AgentChatMessage?,
    val onQuote: (AgentChatMessage) -> Unit,
    val onRegenerate: (AgentChatMessage) -> Unit,
    val onEditResend: (AgentChatMessage) -> Unit,
    val onClearQuote: () -> Unit,
    val onCancelEditing: () -> Unit,
    val onSubmit: (String) -> Unit
)

@Composable
internal fun rememberAgentMessageActions(context: Context, busyMessage: String): AgentMessageActionsState {
    var quoted by remember { mutableStateOf<AgentChatMessage?>(null) }
    var editing by remember { mutableStateOf<AgentChatMessage?>(null) }
    return remember(context, busyMessage, quoted, editing) {
        AgentMessageActionsState(
            quoted = quoted,
            editing = editing,
            onQuote = {
                editing = null
                quoted = it
            },
            onRegenerate = {
                if (!MaodouAgentTurnEditor.regenerate(context, it)) {
                    Toast.makeText(context, busyMessage, Toast.LENGTH_SHORT).show()
                }
            },
            onEditResend = {
                quoted = null
                editing = it
            },
            onClearQuote = { quoted = null },
            onCancelEditing = { editing = null },
            onSubmit = { text ->
                val target = editing
                if (target != null) {
                    if (!MaodouAgentTurnEditor.editAndResend(context, target, text)) {
                        Toast.makeText(context, busyMessage, Toast.LENGTH_SHORT).show()
                    }
                    editing = null
                } else {
                    MaodouAgentService.send(context, AgentQuoteContextPolicy.compose(text, quoted))
                    quoted = null
                }
            }
        )
    }
}
