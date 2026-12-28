package com.maodouchat.ui.screen.chatdetail

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import com.kyant.backdrop.backdrops.layerBackdrop
import com.maodouchat.core.model.ChatDetailMessageLabels
import com.maodouchat.perf.CoalescedScroller
import com.maodouchat.ui.component.secretPageBlindWatermark
import com.maodouchat.ui.theme.LocalLiquidGlassBackdrop
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.ui.theme.ProvideSampledBackdropScope
import kotlinx.coroutines.CoroutineScope
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.domain.conversation.ChatTopicPolicy
import com.maodouchat.domain.messaging.resolveChatDetailSenderName
import kotlin.math.roundToInt

/** 主内容组装：字号缩放 provider + 密聊水印框 + 入口对话框 + 液态背景 provider + Scaffold（顶栏/横幅/搜索/多选/时间线/输入区）+ 下半区对话框。 */
@Composable
internal fun ChatDetailContentPane(
    state: ChatDetailUiState,
    viewModel: ChatDetailViewModel,
    context: Context,
    appearance: ChatDetailAppearanceState,
    appearanceDerived: ChatDetailAppearanceDerived,
    dialogs: ChatDetailDialogState,
    flows: ChatDetailConversationFlowState,
    schedule: ChatDetailScheduleState,
    chatLock: ChatDetailChatLockState,
    aiPanels: ChatDetailAiPanelState,
    contactSheets: ChatDetailContactSheetState,
    groupCall: ChatDetailGroupCallState,
    pickers: ChatDetailPickers,
    search: ChatDetailSearchState,
    searchDerived: ChatDetailSearchDerived,
    aiResults: ChatDetailAiResultState,
    messageActions: ChatDetailMessageActionState,
    sendPending: ChatDetailSendPendingState,
    particles: ChatDetailParticleState,
    targets: ChatDetailMessageTargetState,
    media: ChatDetailFullscreenMediaState,
    drafts: ChatDetailDraftState,
    listDerived: ChatDetailListDerived,
    listState: LazyListState,
    listScrollScope: CoroutineScope,
    labels: ChatDetailMessageLabels,
    chatAiSurfacesVisible: Boolean,
    chatListScroller: CoalescedScroller,
    bubbleBounds: ChatDetailBubbleBoundsState,
    scroll: ChatDetailScrollState,
    aiSafety: ChatDetailAiSafetyState,
    muteExpiry: ChatDetailMuteExpiryState,
    chatSnackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onOpenGroupDetail: (chatId: String) -> Unit,
    onOpenProfile: ((userId: String) -> Unit)?,
    onOpenStarredMessages: (chatId: String) -> Unit,
    onOpenMediaCenter: (chatId: String) -> Unit,
    onOpenCallHistory: (() -> Unit)?,
    onVoiceCall: (contactId: String, contactName: String) -> Unit,
    onVideoCall: (contactId: String, contactName: String) -> Unit,
    onOpenAiTasks: (chatId: String) -> Unit,
) {
    val effectiveChatId = state.chat?.id?.ifBlank { viewModel.activeChatId }.orEmpty().ifBlank { viewModel.chatId }
    val isSyncedGroupChat = state.chatIsGroup &&
        state.chat?.isChannel != true &&
        state.chat?.isSecret != true &&
        state.isSecretChat != true
    val isMutedInGroup = muteExpiry.muteTick.let { state.myMutedUntil > System.currentTimeMillis() }
    val topicSyncStatus = androidx.compose.runtime.remember(effectiveChatId) { ChatTopicSyncStatus() }
    val topicState = rememberChatDetailTopicState(
        chatId = effectiveChatId,
        context = context,
        isSyncedGroup = isSyncedGroupChat,
        currentUserId = state.currentUserId,
        myMemberRole = state.myMemberRole,
        isMuted = isMutedInGroup,
        isContactBlocked = state.isContactBlocked,
        syncStatus = topicSyncStatus,
    )
    ChatDetailTopicNavigationEffects(
        effectiveChatId = effectiveChatId,
        state = state,
        topicState = topicState,
        syncStatus = topicSyncStatus,
        context = context,
        onConsumeTopicTarget = { viewModel.consumeNavigationTopicTarget() },
    )
    val topicSummaries = androidx.compose.runtime.remember(
        topicState.data,
        state.messages,
        state.currentUserId,
        topicState.isSyncedGroup,
    ) {
        ChatTopicPolicy.summarizeTopics(
            data = topicState.data,
            messages = state.messages,
            previewOf = { "" },
            currentUserId = state.currentUserId,
            isSyncedGroup = topicState.isSyncedGroup,
        )
    }
    val topicsUnreadCount = ChatTopicPolicy.totalUnreadMessages(topicSummaries)
    val hasUnreadTopics = ChatTopicPolicy.totalUnreadTopics(topicSummaries) > 0
    // 横屏手机 + IME 时顶栏让位：不收起的话 411dp 屏上 body 只剩个位数 dp，
    // 消息列表被 weight(1f) 压成 0（顶栏 84 + 输入区 66 + IME 252 > 屏高）。
    val density = LocalDensity.current
    val collapseTopBar = shouldCollapseChatTopBarForIme(
        imeVisible = WindowInsets.ime.getBottom(density) > 0,
        // 用窗口真实容器高度（多窗口/折叠屏与 Configuration 可能不一致）。
        windowHeightDp = with(density) {
            LocalWindowInfo.current.containerSize.height.toDp().value.roundToInt()
        },
    )
    val topBarScrollProgress by animateFloatAsState(
        targetValue = if (listState.canScrollBackward) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.9f, stiffness = 520f),
        label = "chatTopBarScrollProgress",
    )
    CompositionLocalProvider(LocalDensity provides appearanceDerived.scaledDensity) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .secretPageBlindWatermark(rememberChatDetailSecretPagePayload(state, context))
    ) {
    ChatDetailRouteEntryDialogs(
        dialogs = dialogs,
        flows = flows,
        state = state,
        viewModel = viewModel,
        sensitiveAuthTitle = labels.sensitiveAuthTitle,
        sensitiveAuthExport = labels.sensitiveAuthExport,
        sensitiveAuthClearHistory = labels.sensitiveAuthClearHistory,
        sensitiveAuthFailed = labels.sensitiveAuthFailed,
    )
    val chatLiquidBackdrop = rememberChatDetailLiquidBackdrop()
    CompositionLocalProvider(LocalLiquidGlassBackdrop provides chatLiquidBackdrop) {
    ChatDetailScaffold(
        snackbarHost = { ChatDetailSnackbarHost(chatSnackbarHostState) },
        // 顶栏/输入栏各自消费 inset，Scaffold 不再重复计入 systemBars。
        contentWindowInsets = ZeroContentWindowInsets,
        topBar = {
            if (!collapseTopBar) {
                // 顶栏（标题/状态/操作/溢出菜单）抽到 ChatDetailTopBar.kt，纯搬移不改判断。
                ChatDetailTopBar(
                    state = state,
                    // G335（第十三批）：滚动到顶部附近触发加载更早消息，派生量收进 scroll 持有类
                    headerStatus = rememberChatHeaderStatus(state, context),
                    participantNamesById = listDerived.participantNamesById,
                    viewModel = viewModel,
                    dialogs = dialogs,
                    schedule = schedule,
                    chatLock = chatLock,
                    flows = flows,
                    search = search,
                    drafts = drafts,
                    contactSheets = contactSheets,
                    groupCall = groupCall,
                    pickers = pickers,
                    onBack = onBack,
                    onOpenGroupDetail = onOpenGroupDetail,
                    onOpenProfile = onOpenProfile,
                    onOpenStarredMessages = onOpenStarredMessages,
                    onOpenMediaCenter = onOpenMediaCenter,
                    onOpenCallHistory = onOpenCallHistory,
                    onVoiceCall = onVoiceCall,
                    onVideoCall = onVideoCall,
                    scrollProgress = topBarScrollProgress,
                    onOpenTopics = { topicState.openTopicsSheet() },
                    topicsCount = topicState.data.topics.size,
                    topicsUnreadCount = topicsUnreadCount,
                    hasUnreadTopics = hasUnreadTopics,
                )
            }
        },
        // 输入区放 bottomBar：横屏 IME 时 body 只剩 ~59dp，留在 body 里会被压成 0 高度不绘制。
        bottomBar = {
            ChatDetailComposerBottomBar {
                // 输入区
                // 输入区接线抽到 ChatDetailComposerSection.kt，纯搬移不改判断。
                ChatDetailComposerSection(
                    state = state,
                    viewModel = viewModel,
                    aiPanels = aiPanels,
                    aiResults = aiResults,
                    schedule = schedule,
                    targets = targets,
                    flows = flows,
                    pickers = pickers,
                    sendPending = sendPending,
                    listScrollScope = listScrollScope,
                    onOpenAiTasks = onOpenAiTasks,
                    editMessage = messageActions.messageToEdit,
                    editDraft = drafts.editDraft,
                    onEditDraftChange = { drafts.editDraft = clipEditDraft(it) },
                    onSaveEdit = {
                        messageActions.messageToEdit?.let { viewModel.editTextMessage(it.id, drafts.editDraft) }
                        messageActions.messageToEdit = null
                        drafts.editDraft = ""
                    },
                    onCancelEdit = {
                        messageActions.messageToEdit = null
                        drafts.editDraft = ""
                    },
                )
            }
        }
    ) { paddingValues ->
        Box(modifier = Modifier.fillMaxSize().layerBackdrop(chatLiquidBackdrop).background(appearanceDerived.backgroundColor)) {
        // 这一层（chatLiquidBackdrop）录的是整个聊天正文；登记为祖先采样层，
        // 正文里再嵌套的 layerBackdrop 才不会反过来采样祖先、绘制链自引用。
        ProvideSampledBackdropScope(chatLiquidBackdrop) {
        // 聊天页壁纸与纹理层抽到同包 ChatDetailBackgroundLayers，纯搬移不改判断。
        ChatDetailBackgroundLayers(
            appearance = appearance,
            chatBackgroundColor = appearanceDerived.backgroundColor,
            // 用主题真实深浅替代系统深浅/palette 身份比较（TG 主题与强制模式下不再误判）
            isDarkChat = com.maodouchat.ui.theme.LocalDarkTheme.current,
        )
        // 输入区已移到 Scaffold.bottomBar：这里的 bottom padding 已包含输入区高度（含 IME/导航栏），
        // 不能再叠加 imePadding，否则会算两遍。
        Column(modifier = Modifier.fillMaxSize().padding(paddingValues)) {
            // 横幅栈组装抽到 ChatDetailBanners.kt 的 ChatDetailBannerStack，纯搬移不改判断。
            ChatDetailBannerStack(
                state = state,
                viewModel = viewModel,
                flows = flows,
                schedule = schedule,
                participantNamesById = listDerived.participantNamesById,
                onOpenProfile = onOpenProfile,
                chatAiSurfacesVisible = chatAiSurfacesVisible,
            )
            // 搜索条 + 多选工具条两块抽到 ChatDetailSearchAndSelection.kt，纯搬移不改判断。
            ChatDetailSearchSection(
                state = state,
                viewModel = viewModel,
                search = search,
                searchResults = searchDerived.searchResults,
                semanticCandidates = searchDerived.semanticCandidates,
                chatAiSurfacesVisible = chatAiSurfacesVisible,
            )
            ChatDetailSelectionSection(
                state = state,
                viewModel = viewModel,
                drafts = drafts,
                messageActions = messageActions,
                dialogs = dialogs,
                messageSelectionMode = listDerived.messageSelectionMode,
                selectedMessages = listDerived.selectedMessages,
                chatClipboardMessageLabel = labels.chatClipboardMessageLabel,
                chatCopiedMsg = labels.chatCopiedMsg,
            )

            ChatTimelinePane(
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                // 消息列表 + 回底 FAB + 空态抽到 ChatDetailTimelineSection.kt，纯搬移不改判断。
                ChatDetailTimelineSection(
                    state = state,
                    viewModel = viewModel,
                    listState = listState,
                    reversedChatItems = listDerived.reversedChatItems,
                    motion = LocalMotionSettings.current,
                    drafts = drafts,
                    messageSelectionMode = listDerived.messageSelectionMode,
                    particles = particles,
                    searchResults = searchDerived.searchResults,
                    search = search,
                    aiSafety = aiSafety,
                    targets = targets,
                    messagesById = listDerived.messagesById,
                    resolveSenderName = { msg, isOwn -> resolveChatDetailSenderName(msg, state, listDerived.participantNamesById, labels.unknownSenderLabel, labels.groupMemberLabel, isOwn) },
                    bubbleBounds = bubbleBounds,
                    media = media,
                    messageActions = messageActions,
                    scroll = scroll,
                    chatListScroller = chatListScroller,
                    chatClipboardTranscriptLabel = labels.chatClipboardTranscriptLabel,
                    onOpenProfile = onOpenProfile,
                )
            }

            // 输入区上方状态条带抽到 ChatDetailComposerStrips.kt，纯搬移不改判断。
            // 留在 body 里（不随输入区下沉）：横屏 IME 时 body 高度为 0，条带自然收起，
            // 不会盖住顶栏；竖屏/无键盘时它仍贴在输入区正上方，几何与修复前一致。
            ChatDetailComposerStrips(
                state = state,
                viewModel = viewModel,
                targets = targets,
                muteExpiry = muteExpiry,
                resolveSenderName = { msg -> resolveChatDetailSenderName(msg, state, listDerived.participantNamesById, labels.unknownSenderLabel, labels.groupMemberLabel, msg.senderId == state.currentUserId) },
            )
        }
        } // ProvideSampledBackdropScope
        }
    }
    }

    // 回复话题串：全屏覆盖层（根 + 后代回复；发送自动 replyTo 根；点回复回主列表定位）。
    if (state.threadRootMessageId != null) {
        ChatDetailThreadView(
            state = state,
            resolveSenderName = { msg -> resolveChatDetailSenderName(msg, state, listDerived.participantNamesById, labels.unknownSenderLabel, labels.groupMemberLabel, msg.senderId == state.currentUserId) },
            onClose = { viewModel.closeThread() },
            onSend = { target, body -> viewModel.sendMessage(replyTarget = target, forceText = body) },
            onJumpToMessage = { messageId ->
                viewModel.closeThread()
                viewModel.jumpToMessage(messageId)
            },
        )
    }

    topicState.activeTopic?.let { activeTopic ->
        val topicMessages = ChatTopicPolicy.visibleMessagesInTopic(
            data = topicState.data,
            topicId = activeTopic.id,
            messages = state.messages,
            currentUserId = state.currentUserId,
        )
        val directAssignedIds = topicState.data.messageTopicIds
            .filterValues { it == activeTopic.id }
            .keys
        val canSendInTopic = topicState.canSendInTopic(activeTopic)
        val liveTopicUnread = ChatTopicPolicy.unreadInfoForTopic(
            data = topicState.data,
            topicId = activeTopic.id,
            messages = state.messages,
            currentUserId = state.currentUserId,
            isSyncedGroup = topicState.isSyncedGroup,
        )
        ChatDetailTopicView(
            topic = activeTopic,
            messages = topicMessages,
            directAssignedMessageIds = directAssignedIds,
            currentUserId = state.currentUserId,
            resolveSenderName = { msg -> resolveChatDetailSenderName(msg, state, listDerived.participantNamesById, labels.unknownSenderLabel, labels.groupMemberLabel, msg.senderId == state.currentUserId) },
            onClose = { topicState.closeTopicView() },
            onEditTopic = { topicState.openEditTopic(it) },
            onJumpToMessage = { messageId ->
                topicState.closeTopicView()
                viewModel.jumpToMessage(messageId)
            },
            focusMessageId = topicSyncStatus.focusMessageId,
            focusTargetVersion = topicSyncStatus.focusTargetVersion,
            focusMessageStillLoading = topicSyncStatus.focusMessageId != null &&
                state.navigationTargetMessageId == topicSyncStatus.focusMessageId,
            onFocusMessageConsumed = { messageId -> topicSyncStatus.clearFocusIfMatches(messageId) },
            onUnassignMessage = { messageId ->
                topicState.assignMessage(messageId, null)
            },
            canManageTopics = topicState.canManageTopics,
            canUnassignMessage = { msg -> topicState.canUnassignMessage(msg, activeTopic) },
            error = topicState.actionError,
            onClearError = { topicState.clearActionError() },
            canSendInTopic = canSendInTopic,
            isMuted = topicState.isEffectivelyMuted,
            isBlocked = state.isContactBlocked,
            sendWarning = topicState.sendWarning,
            onClearSendWarning = { topicState.clearSendWarning() },
            entryUnreadInfo = topicState.entryUnreadFor(activeTopic.id),
            liveUnreadCount = liveTopicUnread.unreadCount,
            isMarkedUnread = liveTopicUnread.isMarkedUnread,
            suppressAutoRead = topicState.suppressAutoReadTopicId == activeTopic.id,
            onMarkRead = { messageId, timestampMs, clearSuppress ->
                topicState.markTopicRead(
                    topicId = activeTopic.id,
                    lastReadMessageId = messageId,
                    lastReadTimestampMs = timestampMs,
                    messages = state.messages,
                    clearSuppress = clearSuppress,
                )
            },
            onMarkUnread = {
                topicState.markTopicUnread(
                    topicId = activeTopic.id,
                    messages = state.messages,
                    closeIfActive = true,
                )
            },
            onSendMessage = { body ->
                if (!topicState.canSendInTopic(activeTopic)) {
                    topicState.actionError = topicState.blockedSendError(activeTopic)
                    false
                } else {
                    topicState.clearActionError()
                    topicState.clearSendWarning()
                    val accepted = viewModel.sendMessage(
                        silent = false,
                        forceText = body,
                        topicId = if (topicState.isSyncedGroup) activeTopic.id else null,
                        onDurableCommitMessage = if (!topicState.isSyncedGroup) {
                            { messageId -> topicState.assignMessage(messageId, activeTopic.id) }
                        } else {
                            null
                        },
                    )
                    if (!accepted) {
                        topicState.sendWarning = viewModel.uiState.value.groupEncryptionWarning
                    }
                    accepted
                }
            },
            onRetryMessage = { messageId ->
                if (!topicState.canSendInTopic(activeTopic)) {
                    topicState.actionError = topicState.blockedSendError(activeTopic)
                } else {
                    topicState.clearActionError()
                    topicState.clearSendWarning()
                    viewModel.retrySendMessage(messageId)
                }
            },
        )
    }

    // 下半区弹窗簇（公告/消息操作/AI/预览/确认/粒子等）抽到 ChatDetailDialogHosts.kt，
    // 纯搬移不改判断。
    ChatDetailLowerDialogHost(
        state = state,
        viewModel = viewModel,
        flows = flows,
        dialogs = dialogs,
        drafts = drafts,
        messageActions = messageActions,
        sendPending = sendPending,
        particles = particles,
        targets = targets,
        media = media,
        pickers = pickers,
        listScrollScope = listScrollScope,
        selectedMessages = listDerived.selectedMessages,
        resolveSenderName = { msg -> resolveChatDetailSenderName(msg, state, listDerived.participantNamesById, labels.unknownSenderLabel, labels.groupMemberLabel, msg.senderId == state.currentUserId) },
        chatAiSurfacesVisible = chatAiSurfacesVisible,
        chatCopiedMsg = labels.chatCopiedMsg,
        chatTranslationCopiedMsg = labels.chatTranslationCopiedMsg,
        chatTranscriptCopiedMsg = labels.chatTranscriptCopiedMsg,
        // 粒子动效启动器收进 ChatDetailTransientStates.kt 的 remember 接线（纯搬移不改判断）。
        onStartParticleEffect = rememberChatDetailParticleLauncher(particles, bubbleBounds, state.currentUserId),
        chatClipboardMessageLabel = labels.chatClipboardMessageLabel,
        chatClipboardTranslationLabel = labels.chatClipboardTranslationLabel,
        chatClipboardTranscriptLabel = labels.chatClipboardTranscriptLabel,
        onOpenProfile = onOpenProfile,
        topicState = topicState,
    )
    } // secret watermark Box
    } // CompositionLocalProvider (chat font scale)
}
