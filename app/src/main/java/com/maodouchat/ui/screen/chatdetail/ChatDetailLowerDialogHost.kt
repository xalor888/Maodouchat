package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.domain.conversation.ParticleAction

import android.annotation.SuppressLint
import com.maodouchat.ui.component.ParticleDeleteEffect
import com.maodouchat.util.RuntimeFlags
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue

import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.conversation.ChatTopicPolicy
import com.maodouchat.domain.messaging.MessagePreviewText
import com.maodouchat.domain.messaging.forwardPreviewText
import com.maodouchat.security.SensitiveClipboard

/**
 * 会话详情「下半区」弹窗簇从 `ChatDetailRoute.kt` 抽出（纯搬移不改判断）：
 * 群公告全文、批量删除确认、消息长按操作面板、AI 图像/文件分析、稍后提醒、图片/视频发送预览、
 * 翻译/举报/复制/编辑/重试/撤回/删除确认、跳转日期、已读回执、转发选择、删除粒子动效。
 *
 * 依赖全经参数注入；组合期内不新增状态所有权，开关读写语义逐字一致。
 */
@SuppressLint("LocalContextGetResourceValueCall") // 资源字符串在回调内读取，非组合作用域；lint 无法区分（同 ChatDetailRoute）
@Composable
internal fun ChatDetailLowerDialogHost(
    state: ChatDetailUiState,
    viewModel: ChatDetailViewModel,
    flows: ChatDetailConversationFlowState,
    dialogs: ChatDetailDialogState,
    drafts: ChatDetailDraftState,
    messageActions: ChatDetailMessageActionState,
    sendPending: ChatDetailSendPendingState,
    particles: ChatDetailParticleState,
    targets: ChatDetailMessageTargetState,
    media: ChatDetailFullscreenMediaState,
    pickers: ChatDetailPickers,
    listScrollScope: kotlinx.coroutines.CoroutineScope,
    selectedMessages: List<Message>,
    resolveSenderName: (Message) -> String?,
    chatAiSurfacesVisible: Boolean,
    chatCopiedMsg: String,
    chatTranslationCopiedMsg: String,
    chatTranscriptCopiedMsg: String,
    onStartParticleEffect: (Message, ParticleAction) -> Unit,
    chatClipboardMessageLabel: String,
    chatClipboardTranslationLabel: String,
    chatClipboardTranscriptLabel: String,
    onOpenProfile: ((String) -> Unit)?,
    topicState: ChatDetailTopicState? = null,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val secretActive = state.isSecretChat == true
    // 群公告全文弹窗
    val groupAnnouncementText = state.chat?.groupAnnouncement?.trim().orEmpty()
    GroupAnnouncementDialog(
        visible = flows.showAnnouncementDialog, announcement = groupAnnouncementText,
        onCopy = {
            if (groupAnnouncementText.isNotBlank()) {
                SensitiveClipboard.copyNonSensitive(
                    context = context,
                    label = context.getString(R.string.group_announcement_copy),
                    text = groupAnnouncementText,
                    reason = SensitiveClipboard.NonSensitiveReason.CHAT_MESSAGE,
                )
                Toast.makeText(context, chatCopiedMsg, Toast.LENGTH_SHORT).show()
            }
            flows.showAnnouncementDialog = false
        },
        onDismiss = { flows.showAnnouncementDialog = false },
    )

    // 批量删除确认对话框（50 行）抽到 ChatDetailBatchDeleteDialog.kt，纯搬移不改判断。
    if (dialogs.showBatchDeleteConfirm) {
        ChatDetailBatchDeleteDialog(
            selectedMessages = selectedMessages,
            currentUserId = state.currentUserId,
            onDelete = { ids -> viewModel.deleteMessagesBatch(ids) },
            onDismiss = { dialogs.showBatchDeleteConfirm = false },
            onSelectionCleared = { drafts.selectedMessageIds = emptySet() },
        )
    }

    messageActions.messageToActions?.let { message ->
        val messagesById = remember(state.messages) { state.messages.associateBy { it.id } }
        val messageTopic = topicState?.let {
            ChatTopicPolicy.resolveTopicForMessage(it.data, message.id, messagesById)
        }
        val directTopic = topicState?.data?.messageTopicIds?.get(message.id)?.let { topicId ->
            topicState.data.topics.firstOrNull { it.id == topicId }
        }
        val canModifyMessageTopic = topicState != null &&
            topicState.canAssignMessage(message) &&
            (directTopic == null || topicState.canUnassignMessage(message, directTopic))
        ChatDetailMessageActionsSheet(
            onMessageToActionsDismiss = { messageActions.messageToActions = null },
            chatCopiedMsg = chatCopiedMsg,
            chatTranslationCopiedMsg = chatTranslationCopiedMsg,
            chatTranscriptCopiedMsg = chatTranscriptCopiedMsg,
            chatClipboardMessageLabel = chatClipboardMessageLabel,
            chatClipboardTranslationLabel = chatClipboardTranslationLabel,
            chatClipboardTranscriptLabel = chatClipboardTranscriptLabel,
            chatAiSurfacesVisible = chatAiSurfacesVisible,
            message = message,
            state = state,
            viewModel = viewModel,
            context = context,
            senderName = resolveSenderName(message),
            onMessageToActions = { messageActions.messageToActions = it },
            onMessageToDelete = { messageActions.messageToDelete = it },
            onMessageToRevoke = { messageActions.messageToRevoke = it },
            onMessagesToForward = { messageActions.messagesToForward = it },
            onMessageToEdit = { messageActions.messageToEdit = it },
            onMessageToRemind = { messageActions.messageToRemind = it },
            onMessageToTranslate = { messageActions.messageToTranslate = it },
            onMessageToReport = { messageActions.messageToReport = it },
            onMessageForReadReceipts = { messageActions.messageForReadReceipts = it },
            onMessageToAnalyzeImage = { messageActions.messageToAnalyzeImage = it },
            onMessageToAnalyzeFile = { messageActions.messageToAnalyzeFile = it },
            onMessageToInfo = { messageActions.messageToInfo = it },
            onEditDraft = { drafts.editDraft = it },
            onReplyTarget = { targets.replyTarget = it },
            onSelectedMessageIds = { drafts.selectedMessageIds = it },
            onMessageForComments = { messageActions.messageForComments = it },
            currentTopic = messageTopic,
            onViewInTopic = if (topicState != null && messageTopic != null) {
                { topicState.openTopic(messageTopic.id, state.messages) }
            } else {
                null
            },
            onAssignTopic = if (canModifyMessageTopic) {
                { topicState.openTopicPicker(message) }
            } else {
                null
            },
        )
    }

    if (topicState != null && topicState.showTopicsSheet) {
        val encryptedLabel = stringResource(R.string.message_preview_encrypted)
        val mediaLabel: (MessageType) -> String = { type ->
            forwardPreviewText(type)?.let { resources.getString(chatMessagePreviewTextResId(it)) }
                ?: encryptedLabel
        }
        val summaries = remember(
            topicState.data,
            state.messages,
            encryptedLabel,
            state.currentUserId,
            topicState.isSyncedGroup,
        ) {
            ChatTopicPolicy.summarizeTopics(
                data = topicState.data,
                messages = state.messages,
                previewOf = { msg ->
                    MessagePreviewText.replyOrQuote(
                        message = msg,
                        mediaLabel = mediaLabel,
                        encryptedPlaceholder = encryptedLabel,
                    )
                },
                currentUserId = state.currentUserId,
                isSyncedGroup = topicState.isSyncedGroup,
            )
        }
        ChatTopicsSheet(
            summaries = summaries,
            onDismiss = { topicState.dismissTopicsSheet() },
            onOpenTopic = { topicId -> topicState.openTopic(topicId, state.messages) },
            onCreateTopic = { topicState.openCreateTopic() },
            onEditTopic = { topic -> topicState.openEditTopic(topic) },
            onTogglePin = { topicId -> topicState.togglePinned(topicId) },
            onToggleClosed = { topicId -> topicState.toggleClosed(topicId) },
            onDeleteTopic = { topicId -> topicState.deleteTopic(topicId) },
            isSyncedGroup = topicState.isSyncedGroup,
            canManageTopics = topicState.canManageTopics,
            isBusy = topicState.isMutating,
            error = topicState.actionError,
            onClearError = { topicState.clearActionError() },
            onMarkTopicRead = { topicId ->
                topicState.markTopicRead(
                    topicId = topicId,
                    messages = state.messages,
                    clearSuppress = true,
                )
            },
            onMarkTopicUnread = { topicId ->
                topicState.markTopicUnread(
                    topicId = topicId,
                    messages = state.messages,
                )
            },
            onMarkAllRead = {
                topicState.markAllTopicsRead(messages = state.messages)
            },
        )
    }

    topicState?.messageForTopicPicker?.let { targetMessage ->
        val messagesById = remember(state.messages) { state.messages.associateBy { it.id } }
        val resolvedTopic = ChatTopicPolicy.resolveTopicForMessage(
            topicState.data,
            targetMessage.id,
            messagesById,
        )
        val directTopicId = topicState.data.messageTopicIds[targetMessage.id]
        val directTopic = directTopicId?.let { id -> topicState.data.topics.firstOrNull { it.id == id } }
        val canRemoveCurrent = directTopic?.let { topicState.canUnassignMessage(targetMessage, it) } ?: false
        ChatTopicPickerDialog(
            topics = topicState.data.topics,
            currentTopicId = resolvedTopic?.id,
            hasDirectAssignment = directTopicId != null,
            onAssign = { topicId -> topicState.assignMessage(targetMessage.id, topicId) },
            onCreateNew = {
                topicState.dismissTopicPicker()
                topicState.openCreateTopic(assignMessageId = targetMessage.id)
            },
            onDismiss = { topicState.dismissTopicPicker() },
            canCreateNew = topicState.canManageTopics,
            canRemoveCurrent = canRemoveCurrent,
            isTopicSelectable = { topic -> topicState.canSelectTopic(topic) },
            isBusy = topicState.isMutating,
            error = topicState.actionError,
        )
    }

    if (topicState != null && topicState.showEditorDialog) {
        ChatTopicEditorDialog(
            initialTopic = topicState.editorTarget,
            error = topicState.editorError,
            onClearError = { topicState.editorError = null },
            onSave = { title, iconEmoji -> topicState.saveTopic(title, iconEmoji) },
            onDismiss = { topicState.dismissEditor() },
            isSaving = topicState.isMutating,
        )
    }

    messageActions.messageForComments?.let { commentMessage ->
        val channelId = state.chat?.takeIf { it.isChannel }?.id.orEmpty()
        if (channelId.isNotBlank() && commentMessage.id.isNotBlank()) {
            val authorNamesById = state.chat?.participants
                ?.associate { it.id to it.displayName }
                .orEmpty()
            // B8：手动「分享到讨论群」。绑定由服务端查询（客户端无缓存），
            // 可见性复用 domain 策略；用户主动点击，故 senderIsChannelAdmin 传 true
            //（该门是为自动镜像设计的防滥用条件，不适用于手动分享）。
            val shareContext = androidx.compose.ui.platform.LocalContext.current
            val shareScope = rememberCoroutineScope()
            val discussionApi = remember { com.maodouchat.network.api.HttpChannelDiscussionApiClient() }
            var boundGroupId by remember(channelId) { mutableStateOf<String?>(null) }
            var shareSucceeded by remember(channelId, commentMessage.id) { mutableStateOf(false) }
            LaunchedEffect(channelId) {
                boundGroupId = discussionApi.getBinding(viewModel.token, channelId).getOrNull()?.groupId
            }
            val mirrorText = shareContext.getString(R.string.channel_post_mirror_text)
            val canShare = boundGroupId != null && com.maodouchat.domain.groups.ChannelPostDiscussionMirrorPolicy.decide(
                mirrorEnabled = true,
                discussionGroupId = boundGroupId,
                postPreview = commentMessage.parsedContent(),
                senderIsChannelAdmin = true,
                translate = { mirrorText },
            ) is com.maodouchat.domain.groups.ChannelPostDiscussionMirrorPolicy.Decision.Mirror
            ChannelCommentsSheet(
                channelId = channelId,
                postId = commentMessage.id,
                currentUserId = state.currentUserId,
                tokenProvider = { viewModel.token },
                authorNamesById = authorNamesById,
                onDismiss = { messageActions.messageForComments = null },
                onShareToDiscussionGroup = if (canShare) {
                    {
                        shareScope.launch {
                            val coordinator = com.maodouchat.channel.ChannelPostMirrorCoordinator(
                                mirrorEnabled = { true },
                                discussionGroupId = boundGroupId,
                                senderIsChannelAdmin = true,
                                translate = { mirrorText },
                                sendGroupMessage = { groupId: String, text: String ->
                                    runCatching {
                                        com.maodouchat.chatdetail.ChatDetailAccess.conversationCommandFacade().send(
                                            com.maodouchat.domain.messaging.SendMessageCommand(
                                                conversationId = groupId,
                                                content = com.maodouchat.domain.messaging.ContentPayload.Text(text = text),
                                                idempotencyKey = java.util.UUID.randomUUID().toString(),
                                            ),
                                        )
                                    }.map { }
                                },
                            )
                            val decision = coordinator.onPostPublished(commentMessage.parsedContent())
                            if (decision is com.maodouchat.domain.groups.ChannelPostDiscussionMirrorPolicy.Decision.Mirror) {
                                shareSucceeded = true
                            }
                        }
                        Unit
                    }
                } else {
                    null
                },
                shareSucceeded = shareSucceeded,
            )
        } else {
            messageActions.messageForComments = null
        }
    }

    messageActions.messageToInfo?.let { message ->
        ChatDetailMessageInfoDialog(
            message = message,
            senderName = resolveSenderName(message),
            isOwn = message.senderId == state.currentUserId,
            onDismiss = { messageActions.messageToInfo = null },
        )
    }

    ChatDetailAiAnalysisDialogs(messageActions = messageActions, viewModel = viewModel, drafts = drafts)

    ChatDetailMessageToolDialogs(messageActions = messageActions, drafts = drafts, viewModel = viewModel)

    // 图片发送前预览（47 行）抽到 ChatDetailSendPreviews.kt，纯搬移不改判断。
    sendPending.imageConfirm?.let { pending ->
        ImageSendPreviewDialog(
            pending = pending,
            onDismiss = { sendPending.imageConfirm = null },
            onRechoose = { viewOnce, spoiler ->
                sendPending.viewOnce = viewOnce
                sendPending.spoiler = spoiler
                listScrollScope.launch {
                    kotlinx.coroutines.yield()
                    runCatching { pickers.image.launch("image/*") }
                        .onFailure {
                            Toast.makeText(
                                context,
                                context.getString(R.string.chat_image_picker_unavailable),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                }
            },
            onSendImage = { p -> viewModel.sendImage(p.uri) },
            onSendSpoilerImage = { p -> viewModel.sendSpoilerImage(p.uri) },
            onSendViewOnceImage = { p -> viewModel.sendViewOnceImage(p.uri) },
        )
    }

    // 视频发送前预览（37 行）抽到 ChatDetailSendPreviews.kt，纯搬移不改判断。
    sendPending.videoConfirm?.let { pending ->
        VideoSendPreviewDialog(
            pending = pending,
            onDismiss = { sendPending.videoConfirm = null },
            onSendVideo = { p -> viewModel.sendVideo(p.uri) },
            onSendSpoilerVideo = { p -> viewModel.sendSpoilerVideo(p.uri) },
            onSendViewOnceVideo = { p -> viewModel.sendViewOnceVideo(p.uri) },
        )
    }






    // 已读回执面板 176 行搬进 `ChatDetailReadReceiptsSheet.kt`。
    messageActions.messageForReadReceipts?.let { receiptMessage ->
        ChatDetailReadReceiptsSheet(
            messageId = receiptMessage.id,
            receipts = state.readReceipts,
            isLoading = state.isLoadingReadReceipts,
            onOpenProfile = onOpenProfile,
            onDismiss = {
                messageActions.messageForReadReceipts = null
                viewModel.clearReadReceipts()
            },
        )
    }

    ChatDetailMutationConfirmDialogs(messageActions = messageActions, state = state, viewModel = viewModel, drafts = drafts, context = context, onStartParticleEffect = onStartParticleEffect, chatClipboardMessageLabel = chatClipboardMessageLabel, chatCopiedMsg = chatCopiedMsg)




    // 转发目标选择弹窗
    // 转发目标选择弹窗（235 行）抽到 ChatDetailForwardPicker.kt，纯搬移不改判断。
    if (messageActions.messagesToForward.isNotEmpty()) {
        ChatDetailForwardPicker(
            messages = messageActions.messagesToForward,
            forwardTargets = state.forwardTargets,
            currentUserId = state.currentUserId,
            onCancel = { messageActions.messagesToForward = emptyList() },
            onForwardBatch = { msgs, targets, note ->
                viewModel.forwardMessagesBatch(msgs, targets, note)
            },
            onSendTextToChat = { chatId, body -> viewModel.sendTextToChat(chatId, body) },
            onSelectionCleared = { drafts.selectedMessageIds = emptySet() },
            onLoadForwardTargets = { viewModel.loadForwardTargets() },
            secretSource = secretActive,
        )
    }


    // 全屏图片/视频查看器（207 行）抽到 ChatDetailFullscreenMedia.kt，纯搬移不改判断。
    media.fullScreenImage?.let { msg ->
        FullscreenImageDialog(
            msg = msg,
            isSecretChat = state.isSecretChat == true,
            onDismiss = { media.fullScreenImage = null },
        )
    }

    media.fullScreenVideo?.let { msg ->
        FullscreenVideoDialog(
            msg = msg,
            isSecretChat = state.isSecretChat == true,
            onDismiss = { media.fullScreenVideo = null },
        )
    }

    // 粒子删除动效：消息泡碎裂为彩色粒子消散（Telegram 风格）
    if (particles.animatingMessageId != null && particles.states.isNotEmpty()) {
        ParticleDeleteEffect(
            particleStates = particles.states,
            onFinished = {
                val targetId = particles.animatingMessageId
                when (particles.action) {
                    ParticleAction.DELETE -> targetId?.let { viewModel.deleteMessage(it) }
                    ParticleAction.REVOKE -> targetId?.let { viewModel.revokeMessage(it) }
                    null -> Unit
                }
                particles.clear()
            }
        )
    }
}
