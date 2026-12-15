package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import com.maodouchat.domain.conversation.isMessageReplyable

/**
 * 长按面板的「选择 / 回复 / 查看回复」三行。
 *
 * 位次对齐 Telegram：回复之后紧接「查看回复」（仅当该根消息有回复时出现），
 * 之后才是复制类、AI 类与管理类（转发排管理类首位）。
 */
@Composable
internal fun ChatDetailMessageActionsReplyItems(
    message: Message,
    state: ChatDetailUiState,
    onSelectedMessageIds: (Set<String>) -> Unit,
    onReplyTarget: (Message?) -> Unit,
    onViewReplies: () -> Unit,
    onMessageToActions: (Message?) -> Unit,
) {
    TextButton(
        onClick = {
            onSelectedMessageIds(setOf(message.id))
            onMessageToActions(null)
        },
        modifier = MessageActionSheetRowModifier
    ) { Text(stringResource(R.string.chat_select_message), modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface) }
    if (isMessageReplyable(message.type)) {
        TextButton(
            onClick = {
                onReplyTarget(message)
                onMessageToActions(null)
            },
            modifier = MessageActionSheetRowModifier
        ) { Text(stringResource(R.string.message_reply), modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface) }
    }
    if ((state.replyCounts[message.id] ?: 0) > 0) {
        TextButton(
            onClick = {
                onViewReplies()
                onMessageToActions(null)
            },
            modifier = MessageActionSheetRowModifier
        ) { Text(stringResource(R.string.chat_view_replies), modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface) }
    }
}
