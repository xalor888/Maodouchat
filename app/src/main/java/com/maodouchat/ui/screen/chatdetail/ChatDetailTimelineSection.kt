package com.maodouchat.ui.screen.chatdetail

import android.annotation.SuppressLint
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maodouchat.R
import com.maodouchat.domain.conversation.ChatItem
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.security.SensitiveClipboard
import com.maodouchat.domain.conversation.UnreadBadgePolicy
import com.maodouchat.domain.conversation.timelineContentType
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.perf.CoalescedScroller
import com.maodouchat.ui.component.BubbleMotionState
import com.maodouchat.ui.component.LocalBubbleMotion
import com.maodouchat.ui.component.EmptyState
import com.maodouchat.ui.component.LocalChatBubbleParentWidth
import com.maodouchat.core.model.EmptyStateType
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.MotionSettings
import com.maodouchat.ui.theme.Primary
import androidx.compose.ui.graphics.Color
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.rememberMotionPulse
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.UserFacingErrorPolicy
import com.maodouchat.util.RuntimeFlags

@SuppressLint("LocalContextGetResourceValueCall") // 资源字符串在回调内读取，非组合作用域；lint 无法区分（同 ChatDetailRoute）
@Composable
internal fun BoxScope.ChatDetailTimelineSection(
    state: ChatDetailUiState,
    viewModel: ChatDetailViewModel,
    listState: LazyListState,
    reversedChatItems: List<ChatItem>,
    motion: MotionSettings,
    drafts: ChatDetailDraftState,
    messageSelectionMode: Boolean,
    particles: ChatDetailParticleState,
    searchResults: List<Message>,
    search: ChatDetailSearchState,
    aiSafety: ChatDetailAiSafetyState,
    targets: ChatDetailMessageTargetState,
    messagesById: Map<String, Message>,
    resolveSenderName: (Message, Boolean) -> String?,
    bubbleBounds: ChatDetailBubbleBoundsState,
    media: ChatDetailFullscreenMediaState,
    messageActions: ChatDetailMessageActionState,
    scroll: ChatDetailScrollState,
    chatListScroller: CoalescedScroller,
    chatClipboardTranscriptLabel: String,
    onOpenProfile: ((String) -> Unit)?,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val contactCardTapHint = stringResource(R.string.chat_contact_card_tap_hint)
    // 群聊回复自动 @ 发送者。原来写在 item 内部，需要读 state.inputText，
    // 于是整条时间线都持有了输入文本；提到这里后行内不再依赖输入态。
    // 注意：回调被 remember 到行里，所以这里必须读实时值（下面的 rememberUpdatedState），
    // 否则会永久捕获首帧的 state（草稿/群标记都过期）。
    val latestState = androidx.compose.runtime.rememberUpdatedState(state)
    val latestItems = androidx.compose.runtime.rememberUpdatedState(reversedChatItems)
    val latestResolveSenderName = androidx.compose.runtime.rememberUpdatedState(resolveSenderName)
    val latestOnOpenProfile = androidx.compose.runtime.rememberUpdatedState(onOpenProfile)
    val watermarkBadges by viewModel.watermarkBadges.collectAsStateWithLifecycle()
    val watermarkBadgeUiMap = remember(watermarkBadges) {
        if (watermarkBadges.isEmpty()) emptyMap()
        else watermarkBadges.mapValues { (_, inspection) -> inspection.toWatermarkBadgeUi() }
    }
    var watermarkBadgeDetail by remember { mutableStateOf<WatermarkBadgeUi?>(null) }
    // 频道会话：仅在 LazyColumn 可见项集合或列表内容变化时触发上报（按 messageId 去重，避免每帧请求）。
    val currentChannelChatId = state.chat?.id?.takeIf { state.chat?.isChannel == true && it.isNotBlank() }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val channelPublisherRepo = remember(context) {
        com.maodouchat.data.repository.ChannelPublisherSettingsSyncRuntime.get(context)
    }
    var channelPublisherSettings by remember(context, currentChannelChatId) {
        mutableStateOf(
            currentChannelChatId?.let { id ->
                channelPublisherRepo.getLocalSettings(id)
            } ?: com.maodouchat.domain.groups.ChannelPublisherSettings(),
        )
    }
    androidx.compose.runtime.LaunchedEffect(currentChannelChatId, channelPublisherRepo) {
        if (currentChannelChatId == null) return@LaunchedEffect
        channelPublisherSettings = channelPublisherRepo.getLocalSettings(currentChannelChatId)
        channelPublisherRepo.syncChannel(currentChannelChatId)?.let { synced ->
            channelPublisherSettings = synced
        }
    }
    androidx.compose.runtime.LaunchedEffect(currentChannelChatId, channelPublisherRepo) {
        if (currentChannelChatId == null) return@LaunchedEffect
        com.maodouchat.util.ChannelPublisherPreferences.changes.collect { change ->
            val activeUserId = channelPublisherRepo.currentOwnerUserId()
            if (
                activeUserId.isNotEmpty() &&
                change.userId == activeUserId &&
                (change.channelId == null || change.channelId == currentChannelChatId)
            ) {
                channelPublisherSettings = channelPublisherRepo.getLocalSettings(currentChannelChatId)
            }
        }
    }
    androidx.compose.runtime.DisposableEffect(lifecycleOwner, context, currentChannelChatId) {
        if (currentChannelChatId == null) {
            return@DisposableEffect onDispose {}
        }
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                channelPublisherSettings =
                    channelPublisherRepo.getLocalSettings(currentChannelChatId)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    androidx.compose.runtime.LaunchedEffect(currentChannelChatId, listState) {
        if (currentChannelChatId == null) return@LaunchedEffect
        androidx.compose.runtime.snapshotFlow {
            val items = latestItems.value
            listState.layoutInfo.visibleItemsInfo.mapNotNull { info ->
                (items.getOrNull(info.index) as? ChatItem.Msg)?.message
            }
        }.collect { visibleMessages ->
            visibleMessages.forEach { message ->
                viewModel.recordChannelMessageView(currentChannelChatId, message)
            }
        }
    }
    val mentionSenderOnReply: (Message) -> Unit = { message ->
        targets.replyTarget = message
        val liveState = latestState.value
        if (liveState.chatIsGroup && message.senderId != liveState.currentUserId) {
            val senderName = latestResolveSenderName.value(message, false)
            if (!senderName.isNullOrBlank()) {
                val mentionToken = "@$senderName"
                val currentText = liveState.inputText
                if (!currentText.contains(mentionToken)) {
                    val base = currentText.trimEnd()
                    viewModel.onInputChange(if (base.isEmpty()) "$mentionToken " else "$base $mentionToken ")
                }
            }
        }
    }
    // 行回调只收一次：现场新建的 lambda 每次重组都是新实例，会让行无法跳过。
    // `remember` 的 key 只放真正会变的东西；回调内部读到的状态在点击时才取值。
    val rowCallbacks = androidx.compose.runtime.remember(
        viewModel,
        targets,
        messageActions,
        drafts,
        media,
        bubbleBounds,
        aiSafety,
        onOpenProfile,
        chatClipboardTranscriptLabel,
    ) {
        ChatDetailTimelineCallbacks(
            jumpToMessage = viewModel::jumpToMessage,
            onBubblePlaced = { id, bounds -> bubbleBounds[id] = bounds },
            onBubbleRemoved = { id -> bubbleBounds.remove(id) },
            onShowFullscreenImage = { media.fullScreenImage = it },
            onShowFullscreenVideo = { media.fullScreenVideo = it },
            onCopyTranscript = { transcript ->
                // 密聊 + SECRET_COPY_BLOCK 时转写文本不得进入剪贴板。
                val liveState = latestState.value
                if (!SecretChatUiPrivacyPolicy.canCopyContent(
                        isSecretChat = liveState.isSecretChat == true,
                        copyBlockEnabled = RuntimeFlags.isEnabled(context, RuntimeFlags.SECRET_COPY_BLOCK),
                    )
                ) {
                    Toast.makeText(context, context.getString(R.string.secret_chat_copy_blocked), Toast.LENGTH_SHORT).show()
                } else {
                    SensitiveClipboard.copyNonSensitive(
                        context = context,
                        label = chatClipboardTranscriptLabel,
                        text = transcript,
                        reason = SensitiveClipboard.NonSensitiveReason.CHAT_MESSAGE,
                    )
                    Toast.makeText(context, context.getString(R.string.chat_transcript_copied), Toast.LENGTH_SHORT).show()
                }
            },
            onReplyWithMention = { msg -> mentionSenderOnReply(msg) },
            onDismissSafetyForMessage = { id -> aiSafety.dismissSafetyForMessage(context, id) },
            onToggleSelection = { ids -> drafts.selectedMessageIds = ids },
            onRetryMessage = { msg -> messageActions.messageToRetry = msg },
            onMessageActions = { msg -> messageActions.messageToActions = msg },
            onOpenProfile = { userId ->
                val openProfile = latestOnOpenProfile.value
                if (openProfile != null) {
                    openProfile(userId)
                } else {
                    Toast.makeText(context, contactCardTapHint, Toast.LENGTH_SHORT).show()
                }
            },
            onShowReadReceipts = { msg -> messageActions.messageForReadReceipts = msg },
            onRequestOpenFile = viewModel::requestOpenFile,
            onPauseFileTransfer = viewModel::pauseFileTransfer,
            onResumeFileTransfer = viewModel::resumeFileTransfer,
            onCancelFileTransfer = viewModel::cancelFileTransfer,
            onRequestMediaAttachment = viewModel::requestMediaAttachment,
            onRequestVoiceTranscript = viewModel::requestVoiceTranscription,
            onSetMessageReaction = viewModel::setMessageReaction,
            onVotePoll = viewModel::votePoll,
            onRevealSpoilerMedia = viewModel::revealSpoilerMedia,
            onMarkViewOnceOpened = viewModel::markViewOnceOpened,
            onSendBotCallback = viewModel::sendBotCallback,
            onLoadReadReceipts = viewModel::loadReadReceipts,
            resolveSenderName = { msg, isOwn -> latestResolveSenderName.value(msg, isOwn) },
            onWatermarkBadgeClick = { badge -> watermarkBadgeDetail = badge },
        )
    }
    // 双栏右栏可能窄于窗口：气泡最大宽取「父宽」而不是窗口宽（TG ChatMessageCell.java:7401）。
    // 气泡动效的列表级单一驱动：整条时间线只创建一条 infinite transition，
    // 各状态图标/位置脉冲/语音转写都读它，且只在 graphicsLayer 绘制阶段读值。
    val hasBubblePulse = remember(state.messages, state.transcribingVoiceMessageIds) {
        state.messages.any { it.status == MessageStatus.SENDING || it.type == MessageType.LOCATION } ||
            state.transcribingVoiceMessageIds.isNotEmpty()
    }
    val sendingPulse = rememberMotionPulse(
        initialValue = 0f,
        targetValue = 1f,
        durationMillis = 900,
        label = "bubbleListSendingPulse",
        active = hasBubblePulse,
        staticValue = 1f,
    )
    val bubbleMotion = remember(sendingPulse) { BubbleMotionState(sendingPulse) }
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    CompositionLocalProvider(LocalChatBubbleParentWidth provides maxWidth) {
    CompositionLocalProvider(LocalBubbleMotion provides bubbleMotion) {
    LazyColumn(
        state = listState,
        reverseLayout = true,
        modifier = Modifier.fillMaxSize().padding(horizontal = MaodouDesign.Spacing.md),
        // Murexide：组内 0dp、跨组 4dp（上下各 2dp），由 ChatMessageRow 自己持有。
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.none)
    ) {
    itemsIndexed(
        reversedChatItems,
        key = { _, item -> item.listKey },
        contentType = { _, item -> item.timelineContentType() }
    ) { index, item ->
        // 单条 item 渲染（231 行）抽到 ChatDetailTimelineItems.kt。
        // 必须是 LazyItemScope 扩展，`Modifier.animateItem` 只在 itemsIndexed 内有效，
        // 降级成普通 Composable 会让重排时的位移动画静默消失。
        ChatDetailTimelineItem(
            index = index,
            item = item,
            inputs = ChatDetailTimelineRowInputs.from(
                state = state,
                messageSelectionMode = messageSelectionMode,
                animatingMessageId = particles.animatingMessageId,
                searchHitMessageId = searchResults.getOrNull(search.searchIndex)?.id,
                navigationHighlightMessageId = targets.navigationHighlightMessageId,
                localSafetyEnabled = aiSafety.localSafetyEnabled,
                dismissedSafetyMessageIds = aiSafety.dismissedSafetyMessageIds,
                messagesById = messagesById,
                allItems = reversedChatItems,
                motion = motion,
                watermarkBadges = watermarkBadgeUiMap,
                channelSignMessages = channelPublisherSettings.signMessages,
                channelIncludeCustomTitle = channelPublisherSettings.includeCustomTitle,
            ),
            selection = drafts.selection,
            callbacks = rowCallbacks,
        )
    }
    if (state.isLoadingOlderMessages) {
        item(key = "older_messages_loading", contentType = "loading") {
            Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = MaodouDesign.Spacing.md),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(modifier = Modifier.size(MaodouDesign.Size.iconAction), strokeWidth = MaodouDesign.Stroke.actionIndicator)
            }
        }
    }
    item(key = "message_list_footer", contentType = "footer") { Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm)) }
    }
    }
    }
    }

    androidx.compose.animation.AnimatedVisibility(
        visible = !scroll.isNearBottom,
        enter = fadeIn(tween(180)) + scaleIn(tween(220), initialScale = 0.86f),
        exit = fadeOut(tween(140)) + scaleOut(tween(160), targetScale = 0.9f),
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(end = MaodouDesign.Spacing.rowGutter, bottom = MaodouDesign.Spacing.md)
    ) {
        Box {
            FloatingActionButton(
                onClick = {
                    scroll.pendingNewMessageCount = 0
                    chatListScroller.scrollToItem(listState, 0)
                },
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = Primary,
                elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 4.dp, pressedElevation = MaodouDesign.Elevation.floating),
                modifier = Modifier.size(46.dp)
            ) {
                Icon(
                    Icons.Outlined.KeyboardArrowDown,
                    contentDescription = stringResource(R.string.chat_scroll_to_latest),
                    modifier = Modifier.size(MaodouDesign.Size.composerIcon)
                )
            }
            if (scroll.pendingNewMessageCount > 0) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = MaodouDesign.Spacing.xs, y = (-4).dp)
                        .size(MaodouDesign.Size.iconCompact)
                        .background(LocalChatPalette.current.unreadRed, CircleShape)
                ) {
                    Text(
                        text = UnreadBadgePolicy.format(scroll.pendingNewMessageCount),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                        color = Color.White
                    )
            }
        }
    }
    }

    // 8.52 UX：初次加载失败（无本地缓存）→ 错误空态 + 重试，区别于真实空会话
    if (!state.isLoading && state.messages.isEmpty() && state.initialLoadError != null) {
        EmptyState(
            title = stringResource(R.string.chat_load_failed_title),
            subtitle = UserFacingErrorPolicy.sanitizeDisplayedCopy(
                state.initialLoadError,
                stringResource(R.string.error_operation_failed)
            ),
            type = EmptyStateType.NETWORK_ERROR,
            actionText = stringResource(R.string.chat_load_failed_retry),
            onAction = { viewModel.reloadChat() },
            modifier = Modifier.align(Alignment.Center).fillMaxWidth()
        )
    } else if (!state.isLoading && state.messages.isEmpty()) {
        EmptyState(
            title = stringResource(R.string.chat_detail_empty_title),
            subtitle = stringResource(R.string.chat_detail_empty_subtitle).takeIf { it.isNotBlank() },
            type = EmptyStateType.CHAT_LIST,
            modifier = Modifier.align(Alignment.Center).fillMaxWidth()
        )
    }
    watermarkBadgeDetail?.let { badge ->
        ChatDetailWatermarkBadgeDialog(
            badge = badge,
            onDismiss = { watermarkBadgeDetail = null },
        )
    }
}
