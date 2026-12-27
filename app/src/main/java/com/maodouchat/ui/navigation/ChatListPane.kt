package com.maodouchat.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import com.maodouchat.navigation.Routes
import com.maodouchat.ui.screen.chatlist.ChatListScreen

/**
 * 会话列表左栏，主容器（宽屏双栏左栏 / 窄屏整屏）与宽屏会话详情目的地共用。
 *
 * 抽出来是为了让「会话列表怎么接线」只有一份：宽屏双栏、宽屏通知进来的会话详情、
 * 手机单栏三处共用同一个 composable，样式与跳转行为不会各写一份而漂移。
 */
@Composable
internal fun ChatListPane(
    navController: NavHostController,
    onChatSelected: (String) -> Unit,
    onNavigateToTab: (Int) -> Unit,
    modifier: Modifier = Modifier,
    openMissedCallsRequest: Long = 0L,
    scrollToTopTrigger: Long = 0L,
    onSelectionModeChange: (Boolean) -> Unit = {},
) {
    Box(modifier = modifier.fillMaxSize()) {
        ChatListScreen(
            onChatClick = onChatSelected,
            onOpenGroupDetail = { chatId -> navController.navigate(Routes.groupDetail(chatId)) },
            onOpenGlobalSearch = { navController.navigate(Routes.GLOBAL_SEARCH) },
            onOpenNotificationCenter = { navController.navigate(Routes.NOTIFICATION_CENTER) },
            onNavigateToTab = onNavigateToTab,
            onOpenScan = { navController.navigate(Routes.SCAN) },
            openMissedCallsRequest = openMissedCallsRequest,
            onVoiceCall = { contactId, contactName ->
                navController.navigate(Routes.call(contactId, contactName, "AUDIO"))
            },
            onVideoCall = { contactId, contactName ->
                navController.navigate(Routes.call(contactId, contactName, "VIDEO"))
            },
            // 长按菜单「查看共享媒体」
            onOpenMediaCenter = { chatId ->
                navController.navigate(Routes.mediaCenter(chatId)) { launchSingleTop = true }
            },
            // 长按菜单「查看收藏」
            onOpenStarredMessages = { chatId ->
                navController.navigate(Routes.starredMessages(chatId)) { launchSingleTop = true }
            },
            // 长按菜单「查看资料」
            onOpenProfile = { userId ->
                navController.navigate(Routes.authorProfile(userId)) { launchSingleTop = true }
            },
            onOpenPublicChannel = { username ->
                navController.navigate(Routes.publicChannel(username)) { launchSingleTop = true }
            },
            scrollToTopTrigger = scrollToTopTrigger,
            onSelectionModeChange = onSelectionModeChange,
        )
    }
}
