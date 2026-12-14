package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.domain.conversation.ParticleAction
import com.maodouchat.domain.conversation.isMessageForwardable

import android.widget.Toast
import androidx.compose.runtime.Composable
import com.maodouchat.core.model.Message
import com.maodouchat.security.SensitiveClipboard
import com.maodouchat.util.RuntimeFlags
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.domain.messaging.ComposerLengthPolicy

/** 下半区弹窗簇：撤回/删除确认、复制操作弹窗、编辑与重发弹窗，原在 ChatDetailLowerDialogHost 内联，纯搬移。 */
@Composable
internal fun ChatDetailMutationConfirmDialogs(
    messageActions: ChatDetailMessageActionState,
    state: ChatDetailUiState,
    viewModel: ChatDetailViewModel,
    drafts: ChatDetailDraftState,
    context: android.content.Context,
    onStartParticleEffect: (Message, ParticleAction) -> Unit,
    chatClipboardMessageLabel: String,
    chatCopiedMsg: String,
) {
    // 长按撤回消息确认弹窗（带粒子动效）
    RevokeMessageConfirmDialog(
        visible = messageActions.messageToRevoke != null,
        sentAtMillis = messageActions.messageToRevoke?.timestamp ?: 0L,
        onRevoke = {
            messageActions.messageToRevoke?.let { onStartParticleEffect(it, ParticleAction.REVOKE) }
            messageActions.messageToRevoke = null
        },
        onDismiss = { messageActions.messageToRevoke = null },
    )

    // 长按删除消息确认弹窗
    // messageActions.messageToDelete 是 by remember 委托属性，不能智能转换——先取局部值（G159b）
    val pendingDelete = messageActions.messageToDelete
    DeleteMessageConfirmDialog(
        visible = pendingDelete != null,
        isOwn = pendingDelete?.senderId == state.currentUserId,
        isForwardable = pendingDelete != null && isMessageForwardable(
            pendingDelete.type,
            isSecretChat = state.isSecretChat == true,
            forwardBlockEnabled = RuntimeFlags.isEnabled(context, RuntimeFlags.SECRET_FORWARD_BLOCK)
        ),
        onDelete = {
            pendingDelete?.let { onStartParticleEffect(it, ParticleAction.DELETE) }
            messageActions.messageToDelete = null
        },
        onForward = {
            pendingDelete?.let {
                messageActions.messagesToForward = listOf(it)
                viewModel.loadForwardTargets()
            }
            messageActions.messageToDelete = null
        },
        onDismiss = { messageActions.messageToDelete = null },
    )

    // G80：消息操作弹窗（58 行）抽到 ChatDetailMessageActionsDialog.kt，纯搬移不改判断。
    messageActions.messageToCopy?.let { msg ->
        ChatDetailMessageActionsDialog(
            msg = msg,
            currentUserId = state.currentUserId,
            isSecretChat = state.isSecretChat == true,
            onDismiss = { messageActions.messageToCopy = null },
            onCopy = {
                SensitiveClipboard.copyNonSensitive(
                    context = context,
                    label = chatClipboardMessageLabel,
                    text = msg.parsedContent(),
                    reason = SensitiveClipboard.NonSensitiveReason.CHAT_MESSAGE,
                )
                Toast.makeText(context, chatCopiedMsg, Toast.LENGTH_SHORT).show()
            },
            onForward = {
                messageActions.messagesToForward = listOf(msg)
                viewModel.loadForwardTargets()
            },
            onEdit = {
                drafts.editDraft = msg.parsedContent()
                messageActions.messageToEdit = msg
            },
            onRevoke = { messageActions.messageToRevoke = msg },
            onDelete = { onStartParticleEffect(msg, ParticleAction.DELETE) },
        )
    }

    EditMessageDialog(
        visible = messageActions.messageToEdit != null,
        draft = drafts.editDraft,
        onDraftChange = { drafts.editDraft = clipEditDraft(it) },
        onSave = {
            messageActions.messageToEdit?.let { viewModel.editTextMessage(it.id, drafts.editDraft) }
            messageActions.messageToEdit = null
        },
        onDismiss = { messageActions.messageToEdit = null },
    )

    // 重发失败消息弹窗
    RetryMessageDialog(
        visible = messageActions.messageToRetry != null,
        waitingDevice = messageActions.messageToRetry?.id?.let { it in state.waitingDeviceMessageIds } == true,
        onRetry = {
            messageActions.messageToRetry?.let { viewModel.retrySendMessage(it.id) }
            messageActions.messageToRetry = null
        },
        onDelete = {
            messageActions.messageToRetry?.let { onStartParticleEffect(it, ParticleAction.DELETE) }
            messageActions.messageToRetry = null
        },
        onDismiss = { messageActions.messageToRetry = null },
    )
}

/**
 * 编辑草稿上限。
 *
 * 旧实现写死 `take(2000)`，但输入框允许发送到 `ComposerLengthPolicy.MAX_LENGTH`（4000），
 * 于是 2000 字以上的消息只要在编辑框里改动一个字符，尾部就会被静默截掉。
 * 这里与发送侧共用同一个上限。
 */
internal fun clipEditDraft(text: String): String = text.take(ComposerLengthPolicy.MAX_LENGTH)
