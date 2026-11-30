package com.maodouchat.ui.navigation

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import com.maodouchat.navigation.MainTab
import com.maodouchat.navigation.Routes
import com.maodouchat.ui.layout.effectiveWidthClass

/**
 * 顶层 `CHAT_DETAIL` 目的地的宽度分级接线。
 *
 * - Compact（手机）：与改造前完全一致——整屏会话详情，返回键回到主容器；
 * - Expanded（平板）：走**同一套**宽屏外壳（[AdaptiveShell]），
 *   左栏会话列表 + 右栏当前会话。
 *
 * 为什么要分这一档：会话详情有两条入口——主容器双栏右栏，以及顶层路由
 * （通知 / 深链 / 群资料跳到某条消息）。如果顶层路由在平板上仍是整屏，
 * 平板用户从通知点进会话就会掉出双栏，旋转屏幕也会「丢聊天位置」。
 * 这里让顶层入口在宽屏下也落进同一套外壳，两条入口体验一致。
 */
@Composable
internal fun AdaptiveChatDetailDestination(
    chatId: String,
    navController: NavHostController,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val widthClass = effectiveWidthClass()
        if (widthClass.supportsTwoPane) {
            val detailNavController = rememberNavController()
            // 每次进入宽屏分支都把当前会话放进右栏——旋转/分级切换后不会空着。
            LaunchedEffect(chatId) {
                detailNavController.navigate(Routes.chatDetailTwoPane(chatId)) { launchSingleTop = true }
            }
            AdaptiveShell(
                widthClass = widthClass,
                selectedTab = MainTab.CHATS,
                onTabSelected = { navController.navigate(Routes.MAIN) { launchSingleTop = true } },
                listPane = {
                    ChatListPane(
                        navController = navController,
                        onChatSelected = { id ->
                            detailNavController.navigate(Routes.chatDetailTwoPane(id)) { launchSingleTop = true }
                        },
                        onNavigateToTab = { navController.navigate(Routes.MAIN) { launchSingleTop = true } },
                        modifier = Modifier.fillMaxSize(),
                    )
                },
                detailPane = {
                    TwoPaneDetailHost(
                        detailNavController = detailNavController,
                        parentNavController = navController,
                    )
                },
            )
        } else {
            ChatDetailPaneContent(
                chatId = chatId,
                onBack = {
                    if (!navController.popBackStack(Routes.MAIN, inclusive = false)) {
                        navController.navigate(Routes.MAIN) { launchSingleTop = true }
                    }
                },
                onVoiceCall = { contactId, contactName ->
                    navController.navigate(Routes.call(contactId, contactName, "AUDIO"))
                },
                onVideoCall = { contactId, contactName ->
                    navController.navigate(Routes.call(contactId, contactName, "VIDEO"))
                },
                onOpenSecretChat = { secretChatId ->
                    navController.navigate(Routes.chatDetail(secretChatId)) { launchSingleTop = true }
                },
                onOpenGroupDetail = { id -> navController.navigate(Routes.groupDetail(id)) },
                onOpenStarredMessages = { id -> navController.navigate(Routes.starredMessages(id)) },
                onOpenMediaCenter = { id -> navController.navigate(Routes.mediaCenter(id)) },
                onOpenAiTasks = { id -> navController.navigate(Routes.aiTasks(id)) },
                onOpenGroupPoll = { id -> navController.navigate(Routes.groupPoll(id)) },
                onOpenGroupCheckin = { id -> navController.navigate(Routes.groupCheckin(id)) },
                onOpenGroupChain = { id -> navController.navigate(Routes.groupChain(id)) },
                onOpenGroupPk = { id -> navController.navigate(Routes.groupPk(id)) },
                onOpenProfile = { userId -> navController.navigate(Routes.authorProfile(userId)) },
                onOpenCallHistory = { navController.navigate(Routes.CALL_HISTORY) },
            )
        }
    }
}
