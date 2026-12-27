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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.ai.AiEntryPolicy
import com.maodouchat.domain.conversation.ChatTopic
import com.maodouchat.domain.conversation.isMessageForwardable
import com.maodouchat.domain.conversation.isMessageGestureEligible
import com.maodouchat.domain.conversation.isMessageReplyable
import com.maodouchat.domain.conversation.MessagePinPolicy
import com.maodouchat.core.model.Message
import com.maodouchat.domain.messaging.MessageActionAvailabilityPolicy
import com.maodouchat.domain.messaging.MessageActionOrderPolicy
import com.maodouchat.domain.messaging.MessageActionSlot
import com.maodouchat.domain.messaging.MessageAiAction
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
    currentTopic: ChatTopic? = null,
    onViewInTopic: (() -> Unit)? = null,
    onAssignTopic: (() -> Unit)? = null,
) {
        val isOwn = message.senderId == state.currentUserId
        val withinEditWindow = MessageEditWindowPolicy.withinWindow(System.currentTimeMillis(), message.timestamp)
        val canForward = isMessageForwardable(message.type, isSecretChat = state.isSecretChat == true, forwardBlockEnabled = RuntimeFlags.isEnabled(context, RuntimeFlags.SECRET_FORWARD_BLOCK))
        val voiceTranscript = message.parsedMeta().voiceTranscript
        val displayedTranslation = message.parsedMeta().displayedTranslation()
        val replyCount = state.replyCounts[message.id] ?: 0
        val canPinMessage = MessagePinPolicy.canPin(
            isGroup = state.chatIsGroup,
            myRole = state.myMemberRole,
            messageType = message.type,
        )
        val allContextAiActions = AiEntryPolicy.contextActionsFor(
            messageType = message.type.name,
            hasTranscript = !voiceTranscript.isNullOrBlank(),
        )
        val allowAiSurfaces = state.isSecretChat != true && chatAiSurfacesVisible
        val showTranslate = allowAiSurfaces && MessageAiAction.TRANSLATE in allContextAiActions
        val showAiContextGroup = allowAiSurfaces && MessageActionOrderPolicy.nonTranslateAiActions(allContextAiActions).isNotEmpty()
        val showChannelComments =
            state.chat?.isChannel == true &&
                message.id.isNotBlank() &&
                isMessageGestureEligible(message.type) &&
                onMessageForComments != null
        val slots = MessageActionOrderPolicy.orderedSheetSlots(
            canReply = isMessageReplyable(message.type),
            hasReplies = replyCount > 0,
            showChannelComments = showChannelComments,
            canPin = canPinMessage,
            showTranslate = showTranslate,
            canEdit = MessageActionAvailabilityPolicy.canEdit(isOwn, withinEditWindow, message.type),
            showAiContextGroup = showAiContextGroup,
            canRevoke = MessageActionAvailabilityPolicy.canRevoke(isOwn, withinEditWindow, message.type),
            canReport = MessageActionAvailabilityPolicy.canReport(isOwn, message.type),
            hasTopic = currentTopic != null && onViewInTopic != null,
            canAssignTopic = isMessageGestureEligible(message.type) && onAssignTopic != null,
        )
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
                    slots.forEach { slot ->
                        when (slot) {
                            MessageActionSlot.SELECT -> MessageActionSheetItem(
                                label = stringResource(R.string.chat_select_message),
                                onClick = {
                                    onSelectedMessageIds(setOf(message.id))
                                    onMessageToActions(null)
                                },
                            )
                            MessageActionSlot.REPLY -> MessageActionSheetItem(
                                label = stringResource(R.string.message_reply),
                                onClick = {
                                    onReplyTarget(message)
                                    onMessageToActions(null)
                                },
                            )
                            MessageActionSlot.VIEW_REPLIES -> ChatDetailMessageViewRepliesAction(
                                replyCount = replyCount,
                                onClick = {
                                    viewModel.openThread(message.id)
                                    onMessageToActions(null)
                                },
                            )
                            MessageActionSlot.VIEW_IN_TOPIC -> currentTopic?.let { topic ->
                                ChatDetailMessageViewInTopicAction(
                                    topic = topic,
                                    onClick = {
                                        onViewInTopic?.invoke()
                                        onMessageToActions(null)
                                    },
                                )
                            }
                            MessageActionSlot.CHANNEL_COMMENTS -> MessageActionSheetItem(
                                label = stringResource(R.string.channel_comments_title),
                                onClick = {
                                    onMessageForComments?.invoke(message)
                                    onMessageToActions(null)
                                },
                            )
                            MessageActionSlot.PIN -> ChatDetailMessagePinAction(
                                message = message,
                                state = state,
                                viewModel = viewModel,
                                onMessageToActions = onMessageToActions,
                            )
                            MessageActionSlot.TRANSLATE -> ChatDetailMessageTranslateAction(
                                message = message,
                                state = state,
                                context = context,
                                onMessageToTranslate = onMessageToTranslate,
                                onMessageToActions = onMessageToActions,
                            )
                            MessageActionSlot.EDIT -> ChatDetailMessageEditAction(
                                message = message,
                                onEditDraft = onEditDraft,
                                onMessageToEdit = onMessageToEdit,
                                onMessageToActions = onMessageToActions,
                            )
                            MessageActionSlot.COPY_GROUP -> ChatDetailMessageCopyActions(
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
                                onMessageToActions = onMessageToActions,
                            )
                            MessageActionSlot.AI_CONTEXT_GROUP -> ChatDetailMessageAiActions(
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
                                includeTranslate = false,
                            )
                            MessageActionSlot.MANAGE_GROUP -> ChatDetailMessageManageActions(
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
                                includeCoreAndTailSlots = false,
                            )
                            MessageActionSlot.ASSIGN_TOPIC -> ChatDetailMessageAssignTopicAction(
                                assignedTopic = currentTopic,
                                onClick = {
                                    onAssignTopic?.invoke()
                                    onMessageToActions(null)
                                },
                            )
                            MessageActionSlot.REVOKE -> ChatDetailMessageRevokeAction(
                                message = message,
                                onMessageToRevoke = onMessageToRevoke,
                                onMessageToActions = onMessageToActions,
                            )
                            MessageActionSlot.REPORT -> ChatDetailMessageReportAction(
                                message = message,
                                onMessageToReport = onMessageToReport,
                                onMessageToActions = onMessageToActions,
                            )
                            MessageActionSlot.DELETE -> ChatDetailMessageDeleteAction(
                                message = message,
                                onMessageToDelete = onMessageToDelete,
                                onMessageToActions = onMessageToActions,
                            )
                        }
                    }
                    MessageActionSheetItem(
                        label = stringResource(R.string.common_cancel),
                        color = LocalChatPalette.current.textSecondary,
                        onClick = onMessageToActionsDismiss,
                    )
                    Spacer(modifier = Modifier.navigationBarsPadding())
            }
        }
}
