package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.domain.conversation.MessagePinPolicy
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.domain.conversation.ReadReceiptPolicy
import com.maodouchat.core.model.Message
import com.maodouchat.domain.messaging.MessageActionAvailabilityPolicy
import com.maodouchat.domain.messaging.MessageEditWindowPolicy
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.core.model.ChatDetailUiState

// 长按弹层的消息管理按钮组：转发/星标/置顶/提醒/重试/回执/编辑/撤回/举报/删除。
@Composable
internal fun ChatDetailMessageManageActions(
    message: Message,
    state: ChatDetailUiState,
    viewModel: ChatDetailViewModel,
    isOwn: Boolean,
    withinEditWindow: Boolean,
    canForward: Boolean,
    onMessagesToForward: (List<Message>) -> Unit,
    onMessageToRemind: (Message?) -> Unit,
    onMessageForReadReceipts: (Message?) -> Unit,
    onEditDraft: (String) -> Unit,
    onMessageToEdit: (Message?) -> Unit,
    onMessageToRevoke: (Message?) -> Unit,
    onMessageToReport: (Message?) -> Unit,
    onMessageToInfo: (Message?) -> Unit,
    onMessageToDelete: (Message?) -> Unit,
    onMessageToActions: (Message?) -> Unit,
) {
    if (canForward) {
        TextButton(
            onClick = {
                onMessagesToForward(listOf(message))
                viewModel.loadForwardTargets()
                onMessageToActions(null)
            },
            modifier = MessageActionSheetRowModifier
        ) { Text(stringResource(R.string.chat_forward), modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface) }
    }
    TextButton(
        onClick = {
            viewModel.toggleStarMessage(message.id)
            onMessageToActions(null)
        },
        modifier = MessageActionSheetRowModifier
    ) { Text(stringResource(if (message.starred) R.string.chat_unstar else R.string.chat_star), modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface) }
    val canPinMessage = MessagePinPolicy.canPin(
        isGroup = state.chatIsGroup,
        myRole = state.myMemberRole,
        messageType = message.type
    )
    if (canPinMessage) {
        val isPinned = state.pinnedMessages.any { it.messageId == message.id }
        TextButton(
            enabled = !state.isTogglingPin,
            onClick = {
                viewModel.togglePinMessage(message.id)
                onMessageToActions(null)
            },
            modifier = MessageActionSheetRowModifier
        ) {
            Text(
                stringResource(if (isPinned) R.string.chat_message_unpin else R.string.chat_message_pin),
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
    // 8.41：消息「稍后提醒」
    TextButton(
        onClick = {
            onMessageToRemind(message)
            onMessageToActions(null)
        },
        modifier = MessageActionSheetRowModifier
    ) { Text(stringResource(R.string.message_reminder_menu), modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface) }
    if (isOwn && message.status == MessageStatus.FAILED) {
        TextButton(
            onClick = {
                viewModel.retrySendMessage(message.id)
                onMessageToActions(null)
            },
            modifier = MessageActionSheetRowModifier
        ) { Text(stringResource(R.string.chat_retry), modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface) }
    }
    if (ReadReceiptPolicy.canViewReceipts(
            viewerId = state.currentUserId,
            senderId = message.senderId,
            isGroup = state.chatIsGroup,
            viewerRole = state.myMemberRole,
        )
    ) {
        TextButton(
            onClick = {
                onMessageForReadReceipts(message)
                viewModel.loadReadReceipts(message.id)
                onMessageToActions(null)
            },
            modifier = MessageActionSheetRowModifier
        ) { Text(stringResource(R.string.chat_read_details), modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface) }
    }
    TextButton(
        onClick = {
            onMessageToInfo(message)
            onMessageToActions(null)
        },
        modifier = MessageActionSheetRowModifier
    ) { Text(stringResource(R.string.chat_message_info), modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface) }
    if (MessageActionAvailabilityPolicy.canEdit(isOwn, withinEditWindow, message.type)) {
        TextButton(
            onClick = {
                onEditDraft(message.parsedContent())
                onMessageToEdit(message)
                onMessageToActions(null)
            },
            modifier = MessageActionSheetRowModifier
        ) { Text(stringResource(R.string.chat_edit), modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface) }
    }
    if (MessageActionAvailabilityPolicy.canRevoke(isOwn, withinEditWindow, message.type)) {
        // 1.152：撤回倒计时（5 分钟窗口，向上取整分钟）。
        // 第 15 轮：剩余分钟从主标题移到 13sp 副标题，对齐 TG ActionBarMenuSubItem 的 subtext。
        val revokeRemainingMin = MessageEditWindowPolicy.remainingMinutes(System.currentTimeMillis(), message.timestamp)
        MessageActionSheetItem(
            label = stringResource(R.string.chat_revoke),
            subtitle = stringResource(R.string.chat_revoke_remaining, revokeRemainingMin),
            color = LocalChatPalette.current.unreadRed,
            onClick = {
                onMessageToRevoke(message)
                onMessageToActions(null)
            },
        )
    }
    if (MessageActionAvailabilityPolicy.canReport(isOwn, message.type)) {
        TextButton(
            onClick = {
                onMessageToReport(message)
                onMessageToActions(null)
            },
            modifier = MessageActionSheetRowModifier
        ) { Text(stringResource(R.string.chat_report), modifier = Modifier.fillMaxWidth(), color = LocalChatPalette.current.unreadRed) }
    }
    TextButton(
        onClick = {
            onMessageToDelete(message)
            onMessageToActions(null)
        },
        modifier = MessageActionSheetRowModifier
    ) { Text(stringResource(R.string.chat_delete), modifier = Modifier.fillMaxWidth(), color = LocalChatPalette.current.unreadRed) }
}
