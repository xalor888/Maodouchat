package com.maodouchat.ui.screen.chatdetail

import androidx.compose.runtime.Composable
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


@Composable
internal fun ChatDetailMessagePinAction(
    message: Message,
    state: ChatDetailUiState,
    viewModel: ChatDetailViewModel,
    onMessageToActions: (Message?) -> Unit,
) {
    val isPinned = state.pinnedMessages.any { it.messageId == message.id }
    MessageActionSheetItem(
        label = stringResource(if (isPinned) R.string.chat_message_unpin else R.string.chat_message_pin),
        enabled = !state.isTogglingPin,
        onClick = {
            viewModel.togglePinMessage(message.id)
            onMessageToActions(null)
        },
    )
}

@Composable
internal fun ChatDetailMessageEditAction(
    message: Message,
    onEditDraft: (String) -> Unit,
    onMessageToEdit: (Message?) -> Unit,
    onMessageToActions: (Message?) -> Unit,
) {
    MessageActionSheetItem(
        label = stringResource(R.string.chat_edit),
        onClick = {
            onEditDraft(message.parsedContent())
            onMessageToEdit(message)
            onMessageToActions(null)
        },
    )
}

@Composable
internal fun ChatDetailMessageRevokeAction(
    message: Message,
    onMessageToRevoke: (Message?) -> Unit,
    onMessageToActions: (Message?) -> Unit,
) {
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

@Composable
internal fun ChatDetailMessageReportAction(
    message: Message,
    onMessageToReport: (Message?) -> Unit,
    onMessageToActions: (Message?) -> Unit,
) {
    MessageActionSheetItem(
        label = stringResource(R.string.chat_report),
        color = LocalChatPalette.current.unreadRed,
        onClick = {
            onMessageToReport(message)
            onMessageToActions(null)
        },
    )
}

@Composable
internal fun ChatDetailMessageDeleteAction(
    message: Message,
    onMessageToDelete: (Message?) -> Unit,
    onMessageToActions: (Message?) -> Unit,
) {
    MessageActionSheetItem(
        label = stringResource(R.string.chat_delete),
        color = LocalChatPalette.current.unreadRed,
        onClick = {
            onMessageToDelete(message)
            onMessageToActions(null)
        },
    )
}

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
    includeCoreAndTailSlots: Boolean = true,
) {
    if (canForward) {
        MessageActionSheetItem(
            label = stringResource(R.string.chat_forward),
            onClick = {
                onMessagesToForward(listOf(message))
                viewModel.loadForwardTargets()
                onMessageToActions(null)
            },
        )
    }
    MessageActionSheetItem(
        label = stringResource(if (message.starred) R.string.chat_unstar else R.string.chat_star),
        onClick = {
            viewModel.toggleStarMessage(message.id)
            onMessageToActions(null)
        },
    )
    val canPinMessage = MessagePinPolicy.canPin(
        isGroup = state.chatIsGroup,
        myRole = state.myMemberRole,
        messageType = message.type
    )
    if (includeCoreAndTailSlots && canPinMessage) {
        ChatDetailMessagePinAction(
            message = message,
            state = state,
            viewModel = viewModel,
            onMessageToActions = onMessageToActions,
        )
    }
    // 消息「稍后提醒」
    MessageActionSheetItem(
        label = stringResource(R.string.message_reminder_menu),
        onClick = {
            onMessageToRemind(message)
            onMessageToActions(null)
        },
    )
    if (isOwn && message.status == MessageStatus.FAILED) {
        MessageActionSheetItem(
            label = stringResource(R.string.chat_retry),
            onClick = {
                viewModel.retrySendMessage(message.id)
                onMessageToActions(null)
            },
        )
    }
    if (ReadReceiptPolicy.canViewReceipts(
            viewerId = state.currentUserId,
            senderId = message.senderId,
            isGroup = state.chatIsGroup,
            viewerRole = state.myMemberRole,
        )
    ) {
        MessageActionSheetItem(
            label = stringResource(R.string.chat_read_details),
            onClick = {
                onMessageForReadReceipts(message)
                viewModel.loadReadReceipts(message.id)
                onMessageToActions(null)
            },
        )
    }
    MessageActionSheetItem(
        label = stringResource(R.string.chat_message_info),
        onClick = {
            onMessageToInfo(message)
            onMessageToActions(null)
        },
    )
    if (includeCoreAndTailSlots && MessageActionAvailabilityPolicy.canEdit(isOwn, withinEditWindow, message.type)) {
        ChatDetailMessageEditAction(
            message = message,
            onEditDraft = onEditDraft,
            onMessageToEdit = onMessageToEdit,
            onMessageToActions = onMessageToActions,
        )
    }
    if (includeCoreAndTailSlots && MessageActionAvailabilityPolicy.canRevoke(isOwn, withinEditWindow, message.type)) {
        ChatDetailMessageRevokeAction(
            message = message,
            onMessageToRevoke = onMessageToRevoke,
            onMessageToActions = onMessageToActions,
        )
    }
    if (includeCoreAndTailSlots && MessageActionAvailabilityPolicy.canReport(isOwn, message.type)) {
        ChatDetailMessageReportAction(
            message = message,
            onMessageToReport = onMessageToReport,
            onMessageToActions = onMessageToActions,
        )
    }
    if (includeCoreAndTailSlots) {
        ChatDetailMessageDeleteAction(
            message = message,
            onMessageToDelete = onMessageToDelete,
            onMessageToActions = onMessageToActions,
        )
    }
}
