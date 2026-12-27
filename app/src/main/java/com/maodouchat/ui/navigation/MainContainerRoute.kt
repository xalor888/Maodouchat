package com.maodouchat.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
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
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.maodouchat.R
import com.maodouchat.navigation.AppNavigationEvents
import com.maodouchat.navigation.MainTab
import com.maodouchat.navigation.Routes
import com.maodouchat.session.CurrentSession
import com.maodouchat.ui.component.FloatingBottomBarContentPadding
import com.maodouchat.ui.component.FloatingBottomBarHeight
import com.maodouchat.ui.layout.WindowWidthClass
import com.maodouchat.ui.layout.WindowWidthClassThresholds
import com.maodouchat.ui.layout.effectiveWidthClass
import com.maodouchat.ui.screen.chatlist.BottomNavBar
import com.maodouchat.ui.screen.chatlist.MainQuickTarget
import com.maodouchat.ui.screen.chatlist.TabQuickMenuOverlay
import com.maodouchat.ui.theme.LocalBackdropLayerScope
import com.maodouchat.ui.theme.LocalLiquidGlassBackdrop
import com.maodouchat.ui.theme.ProvideSampledBackdropScope
import com.maodouchat.ui.theme.LocalLiquidGlassEnabled
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.ui.theme.MotionTokens
import com.maodouchat.util.ChromePreferences
import com.maodouchat.util.HapticGate
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 横屏手机（矮窗 + Compact）且开着悬浮玻璃 dock 时，dock 改为在布局底部占一条高度，
 * 不再浮在列表上方。竖屏 / 平板横屏 / 关掉悬浮 dock 时保持原来的浮层行为。
 */
internal fun reserveFloatingDockSpace(
    widthClass: WindowWidthClass,
    windowHeightDp: Int,
    floatingDock: Boolean,
): Boolean = floatingDock &&
    widthClass == WindowWidthClass.Compact &&
    windowHeightDp < WindowWidthClassThresholds.MIN_LANDSCAPE_HEIGHT_DP

/**
 * 主框架容器，宽度分级外壳 + Tab 切换。
 *
 * - Compact（<600dp，手机竖屏 / 手机横屏）：悬浮玻璃底栏 + 状态保留型
 *   HorizontalPager + 长按快捷菜单 + 滚动自动收放（改造前的行为，逐字保留）；
 * - Medium（600–839dp）：左侧紧凑 NavigationRail + 单栏；
 * - Expanded（≥840dp）：左侧展开 NavigationRail + 双栏（左 Tab 内容 / 右会话详情）。
 *
 * 宽度分级见 [com.maodouchat.ui.layout.WindowWidthClass]。
 *
 * 关键约束：宽度分级切换不重建 NavHost，也不重建详情宿主：
 * 详情用的嵌套 `NavHost` 由 [rememberNavController] 在稳定位置创建，
 * 旋转屏幕 / 切换 Tab 都不会丢聊天位置。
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

    val serverIdentity by com.maodouchat.network.ServerIdentity.current.collectAsStateWithLifecycle()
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

    val liquidGlassEnabled = LocalLiquidGlassEnabled.current
    val floatingDockOn by ChromePreferences.floatingDock.collectAsStateWithLifecycle()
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

    // 双栏详情宿主（嵌套 NavHost）活在稳定位置：宽度分级切换 / Tab 切换
    // 都不重建它，旋转屏幕不丢聊天位置。
    val detailNavController = rememberNavController()

    CompositionLocalProvider(LocalLiquidGlassBackdrop provides liquidBackdrop) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val widthClass = effectiveWidthClass()
        // 横屏手机：悬浮 dock 不再压在列表上，而是在布局底部占一条自己的高度。
        // 411dp 屏上 dock（82dp + 导航条）会盖住会话行，列表内容还会从半透明胶囊下透出来；
        // 预留同高空间后列表在 dock 上沿结束，dock 仍然贴底（导航条上方）。
        // 竖屏 / 平板横屏不预留，保持原来的浮层行为。
        val reserveDockSpace = reserveFloatingDockSpace(
            widthClass = widthClass,
            windowHeightDp = maxHeight.value.roundToInt(),
            floatingDock = collapsibleDock,
        )
        val dockSpace = if (reserveDockSpace) {
            (FloatingBottomBarHeight + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()) *
                dockProgress
        } else {
            0.dp
        }
        // 点击会话：Expanded 走右栏（嵌套图），其余档走顶层全屏路由。
        val onChatClick: (String) -> Unit = { chatId ->
            if (widthClass.supportsTwoPane) {
                detailNavController.navigateToTwoPaneChat(chatId)
            } else {
                navController.navigate(Routes.chatDetail(chatId))
            }
        }
        // 双栏右栏开着会话时，系统返回先关掉右栏会话而不是退出应用。
        // 状态直接取嵌套图的当前目的地，会话页自己的返回箭头 pop 之后，
        // 这里也会同步失效，不会出现「按系统返回没反应」。
        val detailEntry by detailNavController.currentBackStackEntryAsState()
        val detailHasChat = detailEntry?.destination?.route == Routes.CHAT_DETAIL_TWO_PANE
        BackHandler(enabled = widthClass.supportsTwoPane && detailHasChat) {
            detailNavController.popBackStack()
        }

        if (widthClass == WindowWidthClass.Compact) {
            // 手机形态：悬浮玻璃底栏 + pager + 长按快捷菜单（改造前逐字保留）
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = dockSpace)
                        .nestedScroll(dockNestedScrollConnection)
                        .layerBackdrop(liquidBackdrop)
                ) {
                    // 登记 liquidBackdrop 为祖先采样层：页内（如设置页 GlassScaffold）再建
                    // 子采样层时，子层才知道不能再回头采样这一层。
                    ProvideSampledBackdropScope(liquidBackdrop) {
                        MainTabPager(
                            pagerState = pagerState,
                            saveableStateHolder = saveableStateHolder,
                            navController = navController,
                            selectedTab = selectedTab,
                            onSelectedTabChange = { selectedTab = it },
                            onChatClick = onChatClick,
                            scrollToTopTriggers = scrollToTopTriggers,
                            onNavigateToTab = { selectOrScrollTop(it) },
                            onSelectionModeChange = { chatSelectionMode = it },
                            onPendingBadgeCountChange = { contactsBadgeCount = it },
                            openMissedCallsRequest = openMissedCallsRequest,
                            userScrollEnabled = mainTabPagerUserScrollEnabled(
                                pagerState = pagerState,
                                selectedTab = selectedTab,
                                chatSelectionMode = chatSelectionMode,
                            ),
                            dockFadeAlpha = if (collapsibleDock && !reserveDockSpace) dockProgress else 0f,
                            modifier = Modifier.fillMaxSize(),
                        )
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
        } else {
            // 宽屏形态：左侧 NavigationRail + （Expanded）双栏
            AdaptiveShell(
                widthClass = widthClass,
                selectedTab = selectedTab,
                onTabSelected = { selectOrScrollTop(it) },
                contactsBadgeCount = contactsBadgeCount,
                listPane = {
                    ProvideSampledBackdropScope(liquidBackdrop) {
                    MainTabPager(
                        pagerState = pagerState,
                        saveableStateHolder = saveableStateHolder,
                        navController = navController,
                        selectedTab = selectedTab,
                        onSelectedTabChange = { selectedTab = it },
                        onChatClick = onChatClick,
                        scrollToTopTriggers = scrollToTopTriggers,
                        onNavigateToTab = { selectOrScrollTop(it) },
                        onSelectionModeChange = { chatSelectionMode = it },
                        onPendingBadgeCountChange = { contactsBadgeCount = it },
                        openMissedCallsRequest = openMissedCallsRequest,
                        // 宽屏用 rail 切 Tab，不再让内容横向滑动（滑动手势留给分隔条）
                        userScrollEnabled = false,
                        // 宽屏没有底部 dock，不需要渐隐遮罩
                        dockFadeAlpha = 0f,
                        modifier = Modifier
                            .fillMaxSize()
                            .layerBackdrop(liquidBackdrop),
                    )
                    }
                },
                detailPane = {
                    TwoPaneDetailHost(
                        detailNavController = detailNavController,
                        parentNavController = navController,
                    )
                },
            )
        }
    }
    }
}
