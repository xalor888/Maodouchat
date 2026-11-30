package com.maodouchat.ui.navigation

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.maodouchat.R
import com.maodouchat.navigation.AppNavigationEvents
import com.maodouchat.navigation.MainTab
import com.maodouchat.navigation.Routes
import com.maodouchat.session.CurrentSession
import com.maodouchat.ui.component.FloatingBottomBarContentPadding
import com.maodouchat.ui.screen.chatlist.BottomNavBar
import com.maodouchat.ui.screen.chatlist.ChatListScreen
import com.maodouchat.ui.screen.chatlist.MainQuickTarget
import com.maodouchat.ui.screen.chatlist.TabQuickMenuOverlay
import com.maodouchat.ui.screen.contacts.ContactsScreen
import com.maodouchat.ui.screen.explore.ExploreScreen
import com.maodouchat.ui.screen.settings.SettingsScreen
import com.maodouchat.ui.theme.LocalBackdropLayerScope
import com.maodouchat.ui.theme.LocalLiquidGlassBackdrop
import com.maodouchat.ui.theme.LocalLiquidGlassEnabled
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.ui.theme.MotionTokens
import com.maodouchat.util.ChromePreferences
import com.maodouchat.util.HapticGate
import kotlinx.coroutines.launch

/**
 * 主框架容器 — 悬浮玻璃底栏 + 状态保留型 HorizontalPager + 长按快捷菜单 + 滚动自动收放
 */
@Composable
internal fun MainContainer(navController: NavHostController) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val motion = LocalMotionSettings.current
    val scope = rememberCoroutineScope()

    var selectedTab by rememberSaveable { mutableIntStateOf(MainTab.CHATS) }
    var openMissedCallsRequest by remember { mutableLongStateOf(0L) }
    var contactsBadgeCount by rememberSaveable { mutableIntStateOf(0) }
    var chatSelectionMode by remember { mutableStateOf(false) }
    var quickMenuTab by remember { mutableStateOf<Int?>(null) }
    val scrollToTopTriggers = remember { mutableStateMapOf<Int, Long>() }

    LaunchedEffect(Unit) {
        AppNavigationEvents.missedCallsEvents().collect { req ->
            if (AppNavigationEvents.missedCallsIsStale(req)) return@collect
            selectedTab = MainTab.CHATS
            openMissedCallsRequest = req.atMillis
            AppNavigationEvents.consumeMissedCalls(req)
        }
    }
    LaunchedEffect(Unit) {
        AppNavigationEvents.contactsEvents().collect { req ->
            if (AppNavigationEvents.contactsIsStale(req)) return@collect
            selectedTab = MainTab.CONTACTS
            AppNavigationEvents.consumeContacts(req)
        }
    }

    val serverIdentity by com.maodouchat.network.ServerIdentity.current.collectAsState()
    var pendingAnnouncement by remember(serverIdentity) {
        mutableStateOf(com.maodouchat.util.ServerAnnouncementNotice.pendingAnnouncement(context))
    }
    if (pendingAnnouncement != null) {
        val announcementText = pendingAnnouncement.orEmpty()
        AlertDialog(
            onDismissRequest = { pendingAnnouncement = null },
            title = { Text(stringResource(R.string.server_announcement_title)) },
            text = { Text(announcementText) },
            confirmButton = {
                TextButton(onClick = {
                    com.maodouchat.util.ServerAnnouncementNotice.markShown(context, announcementText)
                    pendingAnnouncement = null
                }) { Text(stringResource(R.string.common_confirm)) }
            }
        )
    }

    val pagerState = rememberPagerState(initialPage = selectedTab, pageCount = { 4 })
    val saveableStateHolder = rememberSaveableStateHolder()

    LaunchedEffect(selectedTab) {
        if (pagerState.currentPage != selectedTab) {
            if (motion.animationsEnabled) pagerState.animateScrollToPage(selectedTab)
            else pagerState.scrollToPage(selectedTab)
        }
    }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            if (page != selectedTab) selectedTab = page
        }
    }

    val liquidGlassEnabled = LocalLiquidGlassEnabled.current
    val floatingDockOn by ChromePreferences.floatingDock.collectAsState()
    val collapsibleDock = liquidGlassEnabled && floatingDockOn
    var dockExpanded by rememberSaveable { mutableStateOf(true) }

    LaunchedEffect(selectedTab, collapsibleDock) { dockExpanded = true }

    val dockNestedScrollConnection = remember(collapsibleDock) {
        var accumulatedDelta = 0f
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (!collapsibleDock || source != NestedScrollSource.UserInput) return Offset.Zero
                val dy = available.y
                if (dy < -4f) {
                    accumulatedDelta = (accumulatedDelta + dy).coerceAtLeast(-120f)
                    if (accumulatedDelta < -36f) dockExpanded = false
                } else if (dy > 4f) {
                    accumulatedDelta = (accumulatedDelta + dy).coerceAtMost(120f)
                    if (accumulatedDelta > 18f) dockExpanded = true
                }
                return Offset.Zero
            }
        }
    }

    val dockVisible = (!chatSelectionMode || selectedTab != MainTab.CHATS) &&
        (!collapsibleDock || dockExpanded || quickMenuTab != null)
    val dockProgress by animateFloatAsState(
        targetValue = if (dockVisible) 1f else 0f,
        animationSpec = motion.tweenSpec(MotionTokens.Fast),
        label = "floatingDockVisibility"
    )
    val dockSlideOffsetPx = with(density) { 124.dp.toPx() } * (1f - dockProgress)

    val selectOrScrollTop: (Int) -> Unit = { targetTab ->
        quickMenuTab = null
        if (selectedTab == targetTab) {
            scrollToTopTriggers[targetTab] = (scrollToTopTriggers[targetTab] ?: 0L) + 1L
            dockExpanded = true
        } else {
            selectedTab = targetTab
            dockExpanded = true
        }
    }

    val longClickActionLabel = stringResource(R.string.chat_more)
    val liquidBackdrop = rememberLayerBackdrop()

    CompositionLocalProvider(LocalLiquidGlassBackdrop provides liquidBackdrop) {
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(dockNestedScrollConnection)
                    .layerBackdrop(liquidBackdrop)
            ) {
                HorizontalPager(
                    state = pagerState,
                    beyondViewportPageCount = 3,
                    userScrollEnabled = selectedTab < MainTab.SETTINGS && !chatSelectionMode,
                    modifier = Modifier.fillMaxSize()
                ) { page ->
                    // 这个 pager 的每一页都在上面的 layerBackdrop 采样层内部。页内的玻璃控件
                    // （顶栏/SearchBar/批量条/长按菜单）必须降级成纯色表面，否则对同一层
                    // drawBackdrop 会让 RenderNode 树自引用递归，冷启动直接 RenderThread 栈溢出。
                    CompositionLocalProvider(LocalBackdropLayerScope provides true) {
                    saveableStateHolder.SaveableStateProvider(key = page) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            when (page) {
                                MainTab.CHATS -> ChatListScreen(
                                    onChatClick = { chatId -> navController.navigate(Routes.chatDetail(chatId)) },
                                    onOpenGroupDetail = { chatId -> navController.navigate(Routes.groupDetail(chatId)) },
                                    onOpenGlobalSearch = { navController.navigate(Routes.GLOBAL_SEARCH) },
                                    onOpenNotificationCenter = { navController.navigate(Routes.NOTIFICATION_CENTER) },
                                    onNavigateToTab = { selectOrScrollTop(it) },
                                    onOpenScan = { navController.navigate(Routes.SCAN) },
                                    openMissedCallsRequest = openMissedCallsRequest,
                                    onVoiceCall = { cid, cname -> navController.navigate(Routes.call(cid, cname, "AUDIO")) },
                                    onVideoCall = { cid, cname -> navController.navigate(Routes.call(cid, cname, "VIDEO")) },
                                    onOpenMediaCenter = { cid -> navController.navigate(Routes.mediaCenter(cid)) { launchSingleTop = true } },
                                    onOpenStarredMessages = { cid -> navController.navigate(Routes.starredMessages(cid)) { launchSingleTop = true } },
                                    onOpenProfile = { uid -> navController.navigate(Routes.authorProfile(uid)) { launchSingleTop = true } },
                                    scrollToTopTrigger = scrollToTopTriggers[MainTab.CHATS] ?: 0L,
                                    onSelectionModeChange = { chatSelectionMode = it }
                                )

                                MainTab.CONTACTS -> ContactsScreen(
                                    onChatCreated = { chatId -> navController.navigate(Routes.chatDetail(chatId)) },
                                    onOpenScan = { navController.navigate(Routes.SCAN) },
                                    onOpenMyQrCode = { navController.navigate(Routes.MY_QR_CODE) },
                                    onPendingBadgeCountChange = { contactsBadgeCount = it },
                                    scrollToTopTrigger = scrollToTopTriggers[MainTab.CONTACTS] ?: 0L
                                )

                                MainTab.EXPLORE -> ExploreScreen(
                                    onNavigateTo = { target ->
                                        when (target) {
                                            "scan" -> navController.navigate(Routes.SCAN)
                                            "moments" -> navController.navigate(Routes.MOMENTS)
                                            "nearby" -> navController.navigate(Routes.NEARBY)
                                            "my_qr_code" -> navController.navigate(Routes.MY_QR_CODE)
                                        }
                                    },
                                    onOpenPost = { postId -> navController.navigate(Routes.postDetail(postId)) { launchSingleTop = true } },
                                    onOpenAuthor = { authorId -> navController.navigate(Routes.authorProfile(authorId)) { launchSingleTop = true } },
                                    scrollToTopTrigger = scrollToTopTriggers[MainTab.EXPLORE] ?: 0L
                                )

                                else -> SettingsScreen(
                                    onLogout = {
                                        navController.navigate(Routes.LOGIN) {
                                            popUpTo(Routes.MAIN) { inclusive = true }
                                        }
                                    },
                                    onOpenAccountSecurity = { navController.navigate(Routes.SETTINGS_ACCOUNT_SECURITY) },
                                    onOpenMyReports = { navController.navigate(Routes.SETTINGS_MY_REPORTS) },
                                    onOpenBlockedUsers = { navController.navigate(Routes.SETTINGS_BLOCKED_USERS) },
                                    onOpenNotifications = { navController.navigate(Routes.SETTINGS_NOTIFICATIONS) },
                                    onOpenAiPrivacy = { navController.navigate(Routes.SETTINGS_AI_PRIVACY) },
                                    onOpenAgent = { navController.navigate(Routes.AGENT) },
                                    onOpenModeration = { navController.navigate(Routes.SETTINGS_MODERATION) },
                                    onOpenGeneral = { navController.navigate(Routes.SETTINGS_GENERAL) },
                                    onOpenMyQrCode = { navController.navigate(Routes.MY_QR_CODE) },
                                    onOpenStarredMessages = { navController.navigate(Routes.starredMessages()) },
                                    onOpenServer = { navController.navigate(Routes.SETTINGS_SERVER) },
                                    onOpenAbout = { navController.navigate(Routes.SETTINGS_ABOUT) },
                                    onOpenMyPosts = {
                                        val myUserId = CurrentSession.ownerUserId()
                                        if (myUserId.isNotBlank()) {
                                            navController.navigate(Routes.authorProfile(myUserId)) { launchSingleTop = true }
                                        }
                                    }
                                )
                            }

                            if (collapsibleDock && dockProgress > 0.02f) {
                                val fadeColor = MaterialTheme.colorScheme.background
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .height(FloatingBottomBarContentPadding)
                                        .graphicsLayer { alpha = dockProgress }
                                        .background(
                                            Brush.verticalGradient(
                                                0f to fadeColor.copy(alpha = 0f),
                                                0.55f to fadeColor.copy(alpha = 0.72f),
                                                1f to fadeColor.copy(alpha = 0.97f),
                                            )
                                        )
                                )
                            }
                        }
                    }
                    }
                }
            }

            TabQuickMenuOverlay(
                quickMenuTab = quickMenuTab,
                onDismiss = { quickMenuTab = null },
                onAction = { target ->
                    quickMenuTab = null
                    when (target) {
                        MainQuickTarget.GLOBAL_SEARCH -> navController.navigate(Routes.GLOBAL_SEARCH)
                        MainQuickTarget.NOTIFICATIONS -> navController.navigate(Routes.NOTIFICATION_CENTER)
                        MainQuickTarget.SCAN -> navController.navigate(Routes.SCAN)
                        MainQuickTarget.MY_QR -> navController.navigate(Routes.MY_QR_CODE)
                        MainQuickTarget.MOMENTS -> navController.navigate(Routes.MOMENTS)
                        MainQuickTarget.ACCOUNT_SECURITY -> navController.navigate(Routes.SETTINGS_ACCOUNT_SECURITY)
                        MainQuickTarget.GENERAL_SETTINGS -> navController.navigate(Routes.SETTINGS_GENERAL)
                        MainQuickTarget.TAB_CONTACTS -> scope.launch { selectOrScrollTop(MainTab.CONTACTS) }
                    }
                }
            )

            if (dockProgress > 0.01f) {
                BottomNavBar(
                    selectedTab = selectedTab,
                    onTabSelected = selectOrScrollTop,
                    contactsBadgeCount = contactsBadgeCount,
                    onTabLongClick = { tab ->
                        HapticGate.perform(context, haptic, HapticFeedbackType.LongPress)
                        dockExpanded = true
                        quickMenuTab = tab
                    },
                    onTabLongClickLabel = { longClickActionLabel },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(WindowInsets(0, 0, 0, 0))
                        .graphicsLayer {
                            translationY = dockSlideOffsetPx
                            alpha = dockProgress
                            val s = 0.95f + 0.05f * dockProgress
                            scaleX = s
                            scaleY = s
                        }
                )
            }
        }
    }
}
