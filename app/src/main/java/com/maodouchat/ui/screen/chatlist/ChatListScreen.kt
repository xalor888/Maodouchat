package com.maodouchat.ui.screen.chatlist

import android.annotation.SuppressLint
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maodouchat.core.model.Chat
import com.maodouchat.domain.messaging.AnnouncementLevelKind
import com.maodouchat.domain.messaging.announcementLevelKind
import com.maodouchat.ui.component.mochi.MaodouToastHost
import com.maodouchat.ui.component.mochi.rememberMaodouToastState
import com.maodouchat.ui.theme.LocalLiquidGlassEnabled
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.util.ChromePreferences
import com.maodouchat.util.PostLoginGuidePreferences

/** Chat list: M3 Large collapsing top bar + per-folder state + glass batch bar. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
@SuppressLint("LocalContextGetResourceValueCall")
fun ChatListScreen(
    onChatClick: (String) -> Unit,
    onOpenGroupDetail: (String) -> Unit,
    onOpenGlobalSearch: () -> Unit,
    onOpenNotificationCenter: () -> Unit,
    onNavigateToTab: (Int) -> Unit,
    onOpenScan: () -> Unit,
    openMissedCallsRequest: Long = 0L,
    onVoiceCall: (String, String) -> Unit = { _, _ -> },
    onVideoCall: (String, String) -> Unit = { _, _ -> },
    onOpenMediaCenter: (String) -> Unit = {},
    onOpenStarredMessages: (String) -> Unit = {},
    onOpenProfile: (String) -> Unit = {},
    onOpenPublicChannel: (String) -> Unit = {},
    scrollToTopTrigger: Long = 0L,
    onSelectionModeChange: (Boolean) -> Unit = {},
    viewModel: ChatListViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val notifUnread by viewModel.notificationCenterUnread.collectAsStateWithLifecycle()
    val motion = LocalMotionSettings.current
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val toastState = rememberMaodouToastState()
    var publicBanner by remember { mutableStateOf<String?>(null) }
    var menuChat by remember { mutableStateOf<Chat?>(null) }
    var showBatchDeleteConfirm by rememberSaveable { mutableStateOf(false) }
    var showThirdPartyServerDialog by rememberSaveable { mutableStateOf(false) }
    var silentUntilChat by remember { mutableStateOf<Chat?>(null) }
    var showMissedCallsSheet by rememberSaveable { mutableStateOf(false) }
    var showFolderManager by rememberSaveable { mutableStateOf(false) }
    var showCreateFolder by rememberSaveable { mutableStateOf(false) }
    var showCreateMenu by remember { mutableStateOf(false) }
    var showPublicChannelLookup by rememberSaveable { mutableStateOf(false) }
    var createFolderName by remember { mutableStateOf("") }
    var createFolderError by remember { mutableStateOf<String?>(null) }
    var renameFolderId by remember { mutableStateOf<String?>(null) }
    var renameFolderName by remember { mutableStateOf("") }
    var renameFolderError by remember { mutableStateOf<String?>(null) }
    var folderMoveChat by remember { mutableStateOf<Chat?>(null) }
    var clearHistoryChat by remember { mutableStateOf<Chat?>(null) }
    var showPostLoginGuide by remember {
        mutableStateOf(PostLoginGuidePreferences.shouldShow(context))
    }

    LaunchedEffect(state.selectionMode) {
        onSelectionModeChange(state.selectionMode)
    }

    LaunchedEffect(state.chats) {
        val ids = state.chats.mapTo(hashSetOf()) { it.id }
        if (menuChat?.let { it.id !in ids } == true) menuChat = null
        if (silentUntilChat?.let { it.id !in ids } == true) silentUntilChat = null
        if (folderMoveChat?.let { it.id !in ids } == true) folderMoveChat = null
        if (clearHistoryChat?.let { it.id !in ids } == true) clearHistoryChat = null
    }

    ChatListScreenRefresh(
        viewModel = viewModel,
        onPublicBannerChange = { publicBanner = it },
    )

    LaunchedEffect(state.createdSecretChatId) {
        val secretId = state.createdSecretChatId ?: return@LaunchedEffect
        viewModel.clearCreatedSecretChat()
        onChatClick(secretId)
    }

    LaunchedEffect(openMissedCallsRequest) {
        if (openMissedCallsRequest > 0L) {
            showMissedCallsSheet = true
            viewModel.markMissedCallsRead()
        }
    }

    LaunchedEffect(state.errorMessage) {
        val msg = state.errorMessage ?: return@LaunchedEffect
        snackbar.showSnackbar(com.maodouchat.core.model.UserFacingErrorPolicy.sanitizeDisplayedCopy(msg, context.getString(com.maodouchat.R.string.chat_refresh_failed_cached)))
        viewModel.clearError()
    }

    ChatListAnnouncementBanner(
        priorityAnnouncement = state.activeAnnouncements.firstOrNull { a ->
            announcementLevelKind(a.level) != AnnouncementLevelKind.INFO
        },
        onAck = { viewModel.ackAnnouncement(it) },
    )

    BackHandler(enabled = state.selectionMode) {
        viewModel.exitSelectionMode()
    }

    val liquidGlass = LocalLiquidGlassEnabled.current
    val floatingDockOn by ChromePreferences.floatingDock.collectAsState()
    val floatingDock = liquidGlass && floatingDockOn
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val layoutTier = rememberChatListLayoutTier()
    val windowWidthDp = rememberChatListWindowWidthDp()
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        // 宽屏（Medium/Expanded）外壳改用左侧 rail，底部没有 tab 栏；此时列表也不再占满整窗。
        // 列表若仍占满整窗（rail 尚未落地的主壳），底部仍有 tab 栏要避让。
        val listSpansWholeWindow =
            maxWidth.value >= windowWidthDp - ChatListLayoutTierThresholds.FULL_BLEED_TOLERANCE_DP
        val bottomBarOverlays = bottomBarOverlaysChatList(layoutTier, listSpansWholeWindow)
        Scaffold(
            modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
            // 顶栏消费状态栏，Scaffold 不再重复计入 systemBars。
            contentWindowInsets = ChatListContentWindowInsets,
            topBar = {
                ChatListTopBar(
                    state = state, viewModel = viewModel, liquidGlass = liquidGlass, notifUnread = notifUnread,
                    showCreateMenu = showCreateMenu, showBatchDeleteConfirm = showBatchDeleteConfirm,
                    showThirdPartyServerDialog = showThirdPartyServerDialog,
                    onShowCreateMenuChange = { showCreateMenu = it },
                    onShowBatchDeleteConfirmChange = { showBatchDeleteConfirm = it },
                    onShowThirdPartyServerDialogChange = { showThirdPartyServerDialog = it },
                    onNavigateToTab = onNavigateToTab, onOpenGlobalSearch = onOpenGlobalSearch,
                    onOpenNotificationCenter = onOpenNotificationCenter, onOpenScan = onOpenScan,
                    onOpenPublicChannelLookup = { showPublicChannelLookup = true },
                    scrollBehavior = scrollBehavior
                )
            },
            containerColor = if (liquidGlass) Color.Transparent else MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbar) },
            floatingActionButton = {
                ChatListFab(
                    state = state, viewModel = viewModel, liquidGlass = liquidGlass, notifUnread = notifUnread,
                    bottomBarOverlays = bottomBarOverlays,
                    showCreateMenu = showCreateMenu, showBatchDeleteConfirm = showBatchDeleteConfirm,
                    showThirdPartyServerDialog = showThirdPartyServerDialog,
                    onShowCreateMenuChange = { showCreateMenu = it },
                    onShowBatchDeleteConfirmChange = { showBatchDeleteConfirm = it },
                    onShowThirdPartyServerDialogChange = { showThirdPartyServerDialog = it },
                    onNavigateToTab = onNavigateToTab, onOpenGlobalSearch = onOpenGlobalSearch,
                    onOpenNotificationCenter = onOpenNotificationCenter, onOpenScan = onOpenScan,
                    onOpenPublicChannelLookup = { showPublicChannelLookup = true }
                )
            },
        ) { padding ->
            ChatListContent(
                paddingValues = padding,
                state = state,
                viewModel = viewModel,
                floatingDock = floatingDock,
                bottomBarOverlays = bottomBarOverlays,
                motion = motion,
                menuChat = menuChat,
                publicBanner = publicBanner,
                showMissedCallsSheet = showMissedCallsSheet,
                showFolderManager = showFolderManager,
                showCreateFolder = showCreateFolder,
                onMenuChatChange = { menuChat = it }, onFolderMoveChatChange = { folderMoveChat = it },
                onPublicBannerChange = { publicBanner = it },
                onShowMissedCallsSheetChange = { showMissedCallsSheet = it },
                onShowFolderManagerChange = { showFolderManager = it },
                onShowCreateFolderChange = { showCreateFolder = it },
                onChatClick = onChatClick,
                onNavigateToTab = onNavigateToTab,
                onOpenGlobalSearch = onOpenGlobalSearch,
                onOpenGroupDetail = onOpenGroupDetail,
                onOpenMediaCenter = onOpenMediaCenter,
                onOpenNotificationCenter = onOpenNotificationCenter,
                onOpenProfile = onOpenProfile,
                onOpenPublicChannel = onOpenPublicChannel,
                onOpenScan = onOpenScan,
                onOpenStarredMessages = onOpenStarredMessages,
                onVideoCall = onVideoCall,
                onVoiceCall = onVoiceCall,
                scrollToTopTrigger = scrollToTopTrigger
            )
        }
        ChatListBatchActions(
            state = state,
            viewModel = viewModel,
            onBatchDeleteConfirm = { showBatchDeleteConfirm = true },
            modifier = Modifier.align(Alignment.BottomCenter)
        )

        MaodouToastHost(
            state = toastState,
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }

    ChatListScreenDialogs(
        state = state,
        viewModel = viewModel,
        menuChat = menuChat,
        clearHistoryChat = clearHistoryChat,
        silentUntilChat = silentUntilChat,
        folderMoveChat = folderMoveChat,
        showBatchDeleteConfirm = showBatchDeleteConfirm,
        showThirdPartyServerDialog = showThirdPartyServerDialog,
        toastState = toastState,
        onMenuChatChange = { menuChat = it },
        onClearHistoryChatChange = { clearHistoryChat = it },
        onSilentUntilChatChange = { silentUntilChat = it },
        onFolderMoveChatChange = { folderMoveChat = it },
        onShowBatchDeleteConfirmChange = { showBatchDeleteConfirm = it },
        onShowThirdPartyServerDialogChange = { showThirdPartyServerDialog = it },
        onOpenMediaCenter = onOpenMediaCenter,
        onOpenStarredMessages = onOpenStarredMessages,
        onOpenProfile = onOpenProfile,
        onOpenGroupDetail = onOpenGroupDetail,
    )

    ChatListFolderDialogs(
        state = state,
        viewModel = viewModel,
        showMissedCallsSheet = showMissedCallsSheet,
        showCreateFolder = showCreateFolder,
        showFolderManager = showFolderManager,
        createFolderName = createFolderName,
        createFolderError = createFolderError,
        renameFolderId = renameFolderId,
        renameFolderName = renameFolderName,
        renameFolderError = renameFolderError,
        folderMoveChat = folderMoveChat,
        onShowMissedCallsSheetChange = { showMissedCallsSheet = it },
        onShowCreateFolderChange = { showCreateFolder = it },
        onShowFolderManagerChange = { showFolderManager = it },
        onCreateFolderNameChange = { createFolderName = it },
        onCreateFolderErrorChange = { createFolderError = it },
        onRenameFolderIdChange = { renameFolderId = it },
        onRenameFolderNameChange = { renameFolderName = it },
        onRenameFolderErrorChange = { renameFolderError = it },
        onFolderMoveChatChange = { folderMoveChat = it },
        onOpenGroupDetail = onOpenGroupDetail,
        onChatClick = onChatClick,
        onVoiceCall = onVoiceCall,
        onVideoCall = onVideoCall,
    )

    ChatListMiscDialogs(
        silentUntilChat = silentUntilChat,
        showPostLoginGuide = showPostLoginGuide,
        onSilentUntilChatChange = { silentUntilChat = it },
        onShowPostLoginGuideChange = { showPostLoginGuide = it },
        onNavigateToTab = onNavigateToTab,
        onOpenScan = onOpenScan,
        toastState = toastState,
    )

    if (showPublicChannelLookup) {
        PublicChannelLookupDialog(
            onDismiss = { showPublicChannelLookup = false },
            onOpenPublicChannel = onOpenPublicChannel,
        )
    }
}
