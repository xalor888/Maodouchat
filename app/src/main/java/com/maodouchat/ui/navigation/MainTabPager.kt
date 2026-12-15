package com.maodouchat.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.navigation.NavHostController
import com.maodouchat.navigation.MainTab
import com.maodouchat.navigation.Routes
import com.maodouchat.session.CurrentSession
import com.maodouchat.ui.component.FloatingBottomBarContentPadding
import com.maodouchat.ui.screen.contacts.ContactsScreen
import com.maodouchat.ui.screen.explore.ExploreScreen
import com.maodouchat.ui.screen.settings.SettingsScreen
import com.maodouchat.ui.theme.LocalBackdropLayerScope
import com.maodouchat.ui.theme.LocalMotionSettings
import androidx.compose.runtime.saveable.SaveableStateHolder

/**
 * 主 pager 的预组合窗口。
 *
 * 4 个 tab 都是重页面（会话列表/联系人/发现/设置）。`beyondViewportPageCount = 3`
 * 等于首帧就把 4 页全部组合，冷启动为三个不可见页面付全价；改成 1 只预组合相邻页，
 * 其余页在滑动进入视口时按需组合（Compose pager 的标准行为）。
 */
internal object MainTabPagerPolicy {
    const val BEYOND_VIEWPORT_PAGES = 1
}

/**
 * 首帧只组合当前页，相邻页**延到下一帧**再预组合。
 *
 * `beyondViewportPageCount = 1` 让首帧同时组合当前页与相邻页：实测一页会话列表
 * 首帧要 167 个 scope，两页就是 363（`docs/render-performance.md` §13）。相邻页在
 * 首帧没有任何可见像素，晚一帧组合不会造成空白——用户不可能在一帧内滑过去。
 *
 * 用 `withFrameNanos` 而不是普通 `LaunchedEffect`：后者可能在首帧绘制前就被
 * Recomposer 应用，等于没有延后。
 */
@Composable
internal fun rememberDeferredBeyondViewportPages(): Int {
    var neighboursReady by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        neighboursReady = true
    }
    return if (neighboursReady) MainTabPagerPolicy.BEYOND_VIEWPORT_PAGES else 0
}

/**
 * 主 pager 横滑开关：设置页锁手势只在 pager 实际停靠该页时生效。
 *
 * `selectedTab` 是导航状态，pager 动画被打断或同步延迟时可能与当前页不一致；
 * 只按它判断会把别的页也锁死（C-08）。两者不一致时放开手势，避免永久锁死。
 */
internal fun mainTabPagerUserScrollEnabled(
    pagerState: PagerState,
    selectedTab: Int,
    chatSelectionMode: Boolean,
): Boolean {
    if (chatSelectionMode) return false
    val settledOnSettings = pagerState.settledPage == MainTab.SETTINGS
    return !(settledOnSettings && selectedTab == MainTab.SETTINGS)
}

/**
 * Tab ↔ pager 双向同步。
 *
 * 单独抽出来是为了让 Robolectric 能用轻量页内容驱动生产接线：真实 [MainTabPager]
 * 的四页会拉起会话/联系人/设置整棵界面，测试无法组合。
 */
@Composable
internal fun MainTabPagerTabSync(
    pagerState: PagerState,
    selectedTab: Int,
    onSelectedTabChange: (Int) -> Unit,
) {
    val motion = LocalMotionSettings.current
    LaunchedEffect(selectedTab) {
        if (pagerState.currentPage != selectedTab) {
            if (motion.animationsEnabled) pagerState.animateScrollToPage(selectedTab)
            else pagerState.scrollToPage(selectedTab)
        }
    }
    // LaunchedEffect(pagerState) 只启动一次；必须读最新 selectedTab，否则会永远拿初始值比较。
    val currentSelectedTab by rememberUpdatedState(selectedTab)
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            if (page != currentSelectedTab) onSelectedTabChange(page)
        }
    }
}

/**
 * 四个主 Tab 的横向 pager —— 手机与宽屏**共用同一份**实现。
 *
 * 手机档：pager 铺满全屏，用户可以左右滑动切 Tab；
 * 宽屏档：pager 放在双栏左栏里，切 Tab 由左侧 NavigationRail 驱动
 * （`userScrollEnabled = false`，横向滑动让给分隔条）。
 *
 * 两种形态共用同一个 [PagerState] 与 [SaveableStateHolder]，
 * 所以宽度分级切换（旋转 / 折叠屏展开）不会丢每个 Tab 的滚动位置。
 */
@Composable
internal fun MainTabPager(
    pagerState: PagerState,
    saveableStateHolder: SaveableStateHolder,
    navController: NavHostController,
    selectedTab: Int,
    onSelectedTabChange: (Int) -> Unit,
    onChatClick: (String) -> Unit,
    scrollToTopTriggers: SnapshotStateMap<Int, Long>,
    onNavigateToTab: (Int) -> Unit,
    onSelectionModeChange: (Boolean) -> Unit,
    onPendingBadgeCountChange: (Int) -> Unit,
    openMissedCallsRequest: Long,
    userScrollEnabled: Boolean,
    dockFadeAlpha: Float,
    modifier: Modifier = Modifier,
) {
    // Tab ↔ pager 双向同步。放在 pager 内部：pager 没被组合时不会去滚一个未挂载的 PagerState。
    MainTabPagerTabSync(pagerState, selectedTab, onSelectedTabChange)

    HorizontalPager(
        state = pagerState,
        beyondViewportPageCount = rememberDeferredBeyondViewportPages(),
        userScrollEnabled = userScrollEnabled,
        modifier = modifier.fillMaxSize(),
    ) { page ->
        // 这个 pager 的每一页都在 layerBackdrop 采样层内部。页内的玻璃控件
        // （顶栏/SearchBar/批量条/长按菜单）必须降级成纯色表面，否则对同一层
        // drawBackdrop 会让 RenderNode 树自引用递归，冷启动直接 RenderThread 栈溢出。
        CompositionLocalProvider(LocalBackdropLayerScope provides true) {
        saveableStateHolder.SaveableStateProvider(key = page) {
            Box(modifier = Modifier.fillMaxSize()) {
                MainTabPage(
                    page = page,
                    navController = navController,
                    onChatClick = onChatClick,
                    scrollToTopTrigger = scrollToTopTriggers[page] ?: 0L,
                    onNavigateToTab = onNavigateToTab,
                    onSelectionModeChange = onSelectionModeChange,
                    onPendingBadgeCountChange = onPendingBadgeCountChange,
                    openMissedCallsRequest = openMissedCallsRequest,
                )
                if (dockFadeAlpha > 0.02f) {
                    val fadeColor = MaterialTheme.colorScheme.background
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(FloatingBottomBarContentPadding)
                            .graphicsLayer { alpha = dockFadeAlpha }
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

/**
 * 单个 Tab 页的内容 —— 四个主 Tab 的接线都在这里，
 * 手机整屏与宽屏左栏共用同一份实现，样式与跳转行为不会各写一份而漂移。
 */
@Composable
private fun MainTabPage(
    page: Int,
    navController: NavHostController,
    onChatClick: (String) -> Unit,
    scrollToTopTrigger: Long,
    onNavigateToTab: (Int) -> Unit,
    onSelectionModeChange: (Boolean) -> Unit,
    onPendingBadgeCountChange: (Int) -> Unit,
    openMissedCallsRequest: Long,
) {
    when (page) {
        MainTab.CHATS -> ChatListPane(
            navController = navController,
            onChatSelected = onChatClick,
            onNavigateToTab = onNavigateToTab,
            openMissedCallsRequest = openMissedCallsRequest,
            scrollToTopTrigger = scrollToTopTrigger,
            onSelectionModeChange = onSelectionModeChange,
        )

        MainTab.CONTACTS -> ContactsScreen(
            onChatCreated = { chatId -> navController.navigate(Routes.chatDetail(chatId)) },
            onOpenScan = { navController.navigate(Routes.SCAN) },
            onOpenMyQrCode = { navController.navigate(Routes.MY_QR_CODE) },
            onVoiceCall = { contactId, contactName ->
                navController.navigate(Routes.call(contactId, contactName, "AUDIO"))
            },
            onPendingBadgeCountChange = { onPendingBadgeCountChange(it) },
            scrollToTopTrigger = scrollToTopTrigger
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
            scrollToTopTrigger = scrollToTopTrigger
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
            onOpenProfile = { navController.navigate(Routes.PROFILE) },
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
}
