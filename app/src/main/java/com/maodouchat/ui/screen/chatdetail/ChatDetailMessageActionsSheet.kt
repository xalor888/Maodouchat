package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.domain.conversation.isMessageForwardable
import com.maodouchat.domain.conversation.isMessageGestureEligible
import com.maodouchat.core.model.Message
import com.maodouchat.domain.messaging.MessageEditWindowPolicy
import com.maodouchat.domain.messaging.displayedTranslation
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.RuntimeFlags
import com.maodouchat.core.model.ChatDetailUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatDetailMessageActionsSheet(
    onMessageToActionsDismiss: () -> Unit,
    chatCopiedMsg: String,
    chatTranslationCopiedMsg: String,
    chatTranscriptCopiedMsg: String,
    chatClipboardMessageLabel: String,
    chatClipboardTranslationLabel: String,
    chatClipboardTranscriptLabel: String,
    chatAiSurfacesVisible: Boolean,
    message: Message,
    state: ChatDetailUiState,
    viewModel: ChatDetailViewModel,
    context: android.content.Context,
    senderName: String?,
    onMessageToActions: (Message?) -> Unit,
    onMessageToDelete: (Message?) -> Unit, onMessageToRevoke: (Message?) -> Unit,
    onMessagesToForward: (List<Message>) -> Unit,
    onMessageToEdit: (Message?) -> Unit,
    onMessageToRemind: (Message?) -> Unit, onMessageToTranslate: (Message?) -> Unit,
    onMessageToReport: (Message?) -> Unit, onMessageForReadReceipts: (Message?) -> Unit,
    onMessageToAnalyzeImage: (Message?) -> Unit, onMessageToAnalyzeFile: (Message?) -> Unit,
    onMessageToInfo: (Message?) -> Unit,
    onEditDraft: (String) -> Unit,
    onReplyTarget: (Message?) -> Unit,
    onSelectedMessageIds: (Set<String>) -> Unit,
    onMessageForComments: ((Message?) -> Unit)? = null,
) {
        val isOwn = message.senderId == state.currentUserId
        val withinEditWindow = MessageEditWindowPolicy.withinWindow(System.currentTimeMillis(), message.timestamp)
        val canForward = isMessageForwardable(message.type, isSecretChat = state.isSecretChat == true, forwardBlockEnabled = RuntimeFlags.isEnabled(context, RuntimeFlags.SECRET_FORWARD_BLOCK))
        val voiceTranscript = message.parsedMeta().voiceTranscript
        val displayedTranslation = message.parsedMeta().displayedTranslation()
        ModalBottomSheet(onDismissRequest = onMessageToActionsDismiss) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 640.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = MaodouDesign.Spacing.lg),
                verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs)
            ) {
                    Text(
                        stringResource(R.string.chat_message_actions),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        // 无障碍：浮层标题标成 heading，TalkBack 才能在面板内按标题导航。
                        modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.sm, vertical = MaodouDesign.Spacing.xs).semantics { heading() }
                    )
                    ReactionPickerRow(
                        onPick = { emoji ->
                            viewModel.setMessageReaction(message.id, emoji)
                            onMessageToActions(null)
                        }
                    )
                    ChatDetailMessageActionsReplyItems(
                        message = message,
                        state = state,
                        onSelectedMessageIds = onSelectedMessageIds,
                        onReplyTarget = onReplyTarget,
                        onViewReplies = { viewModel.openThread(message.id) },
                        onMessageToActions = onMessageToActions,
                    )
                    if (
                        state.chat?.isChannel == true &&
                        message.id.isNotBlank() &&
                        isMessageGestureEligible(message.type) &&
                        onMessageForComments != null
                    ) {
                        MessageActionSheetItem(
                            label = stringResource(R.string.channel_comments_title),
                            onClick = {
                                onMessageForComments(message)
                                onMessageToActions(null)
                            },
                        )
                    }
                    ChatDetailMessageCopyActions(
                        message = message,
                        state = state,
                        context = context,
                        senderName = senderName,
                        voiceTranscript = voiceTranscript,
                        displayedTranslation = displayedTranslation,
                        chatCopiedMsg = chatCopiedMsg,
                        chatTranslationCopiedMsg = chatTranslationCopiedMsg,
                        chatTranscriptCopiedMsg = chatTranscriptCopiedMsg,
                        chatClipboardMessageLabel = chatClipboardMessageLabel,
                        chatClipboardTranslationLabel = chatClipboardTranslationLabel,
                        chatClipboardTranscriptLabel = chatClipboardTranscriptLabel,
                        onMessageToActions = onMessageToActions,)
                    ChatDetailMessageAiActions(
                        message = message,
                        state = state,
                        viewModel = viewModel,
                        context = context,
                        voiceTranscript = voiceTranscript,
                        chatAiSurfacesVisible = chatAiSurfacesVisible,
                        onMessageToTranslate = onMessageToTranslate,
                        onMessageToAnalyzeImage = onMessageToAnalyzeImage,
                        onMessageToAnalyzeFile = onMessageToAnalyzeFile,
                        onMessageToActions = onMessageToActions,
                    )
                    ChatDetailMessageManageActions(
                        message = message,
                        state = state,
                        viewModel = viewModel,
                        isOwn = isOwn,
                        withinEditWindow = withinEditWindow,
                        canForward = canForward,
                        onMessagesToForward = onMessagesToForward,
                        onMessageToRemind = onMessageToRemind,
                        onMessageForReadReceipts = onMessageForReadReceipts,
                        onEditDraft = onEditDraft,
                        onMessageToEdit = onMessageToEdit,
                        onMessageToRevoke = onMessageToRevoke,
                        onMessageToReport = onMessageToReport,
                        onMessageToInfo = onMessageToInfo,
                        onMessageToDelete = onMessageToDelete,
                        onMessageToActions = onMessageToActions,
                    )
    TextButton(onClick = onMessageToActionsDismiss, modifier = MessageActionSheetRowModifier) {
                        Text(stringResource(R.string.common_cancel), modifier = Modifier.fillMaxWidth(), color = LocalChatPalette.current.textSecondary)
                    }
                    Spacer(modifier = Modifier.navigationBarsPadding())
            }
        }
}
