package com.maodouchat.ui.screen.chatdetail

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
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
    MessageActionSheetItem(
        label = stringResource(R.string.chat_select_message),
        onClick = {
            onSelectedMessageIds(setOf(message.id))
            onMessageToActions(null)
        },
    )
    if (isMessageReplyable(message.type)) {
        MessageActionSheetItem(
            label = stringResource(R.string.message_reply),
            onClick = {
                onReplyTarget(message)
                onMessageToActions(null)
            },
        )
    }
    val replyCount = state.replyCounts[message.id] ?: 0
    if (replyCount > 0) {
        ChatDetailMessageViewRepliesAction(
            replyCount = replyCount,
            onClick = {
                onViewReplies()
                onMessageToActions(null)
            },
        )
    }
}

@Composable
internal fun ChatDetailMessageViewRepliesAction(
    replyCount: Int,
    onClick: () -> Unit,
) {
    MessageActionSheetItem(
        label = stringResource(R.string.chat_view_replies),
        subtitle = pluralStringResource(R.plurals.chat_reply_count, replyCount, replyCount),
        onClick = onClick,
    )
}
