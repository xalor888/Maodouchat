package com.maodouchat.ui.navigation

import android.net.Uri
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.maodouchat.ui.screen.chatdetail.AiTasksScreen
import com.maodouchat.ui.screen.chatdetail.GroupDetailScreen
import com.maodouchat.ui.screen.chatdetail.GroupDetailViewModel
import com.maodouchat.ui.screen.chatdetail.GroupEditScreen
import com.maodouchat.ui.screen.chatdetail.GroupInviteQrScreen
import com.maodouchat.ui.screen.chatdetail.MediaCenterScreen
import com.maodouchat.ui.screen.chatdetail.StarredMessagesScreen
import com.maodouchat.ui.screen.chatlist.ChatListViewModel
import com.maodouchat.navigation.Routes

/**
 * 聊天域目的地（自 `NavGraph.kt` 迁出的第六个 feature 簇，最大的一块）。
 * 只依赖 `navController`；逐字搬运，行为不变。
 */
fun NavGraphBuilder.chatDestinations(navController: NavHostController) {
    composable(
        route = Routes.CHAT_DETAIL,
        arguments = listOf(
            navArgument("chatId") { type = NavType.StringType },
            navArgument("messageId") { type = NavType.StringType; nullable = true; defaultValue = null },
            navArgument("topicId") { type = NavType.StringType; nullable = true; defaultValue = null },
        )
    ) { entry ->
        val chatIdArg = Uri.decode(entry.arguments?.getString("chatId") ?: "")
        val messageIdArg = entry.arguments?.getString("messageId")?.takeIf(String::isNotBlank)
        val topicIdArg = entry.arguments?.getString("topicId")?.takeIf(String::isNotBlank)
        // 宽度分级接线：手机整屏、平板双栏（与主容器共用同一套宽屏外壳）。
        AdaptiveChatDetailDestination(
            chatId = chatIdArg,
            messageId = messageIdArg,
            topicId = topicIdArg,
            navController = navController,
        )
    }

    composable(
        route = Routes.GROUP_DETAIL,
        arguments = listOf(navArgument("chatId") { type = NavType.StringType })
    ) { entry ->
        val groupViewModel: GroupDetailViewModel = viewModel(entry)
        val groupChatId = Uri.decode(entry.arguments?.getString("chatId") ?: "")
        GroupDetailScreen(
            onBack = { navController.popBackStack() },
            viewModel = groupViewModel,
            onEditGroup = { id -> navController.navigate(Routes.groupEdit(id)) },
            onOpenGroupInvite = { id -> navController.navigate(Routes.groupInvite(id)) },
            // 点击群成员查看资料
            onOpenProfile = { userId -> navController.navigate(Routes.authorProfile(userId)) },
            onOpenGroupPoll = { id -> navController.navigate(Routes.groupPoll(id)) },
            onOpenGroupCheckin = { id -> navController.navigate(Routes.groupCheckin(id)) },
            onOpenGroupChain = { id -> navController.navigate(Routes.groupChain(id)) },
            onOpenGroupPk = { id -> navController.navigate(Routes.groupPk(id)) },
            onOpenMessage = { messageId ->
                navController.navigate(Routes.chatDetail(groupChatId, messageId)) {
                    popUpTo(Routes.GROUP_DETAIL) { inclusive = true }
                    launchSingleTop = true
                }
            },
            onOpenAgent = { navController.navigate(Routes.AGENT) },
            onOpenChannelStats = { id -> navController.navigate(Routes.channelStats(id)) },
        )
    }

    composable(
        route = Routes.GROUP_EDIT,
        arguments = listOf(navArgument("chatId") { type = NavType.StringType })
    ) { entry ->
        val detailEntry = remember(entry) { navController.getBackStackEntry(Routes.GROUP_DETAIL) }
        val mainEntry = remember(entry) { navController.getBackStackEntry(Routes.MAIN) }
        val groupViewModel: GroupDetailViewModel = viewModel(detailEntry)
        val chatListViewModel: ChatListViewModel = viewModel(mainEntry)
        val groupChatId = Uri.decode(entry.arguments?.getString("chatId") ?: "")
        GroupEditScreen(
            onBack = { navController.popBackStack() },
            onOpenFederation = { navController.navigate(Routes.channelFederation(groupChatId)) },
            onOpenPublicChannel = { username -> navController.navigate(Routes.publicChannel(username)) },
            onDissolved = {
                chatListViewModel.removeDissolvedChat(groupChatId)
                if (!navController.popBackStack(Routes.MAIN, inclusive = false)) {
                    navController.navigate(Routes.MAIN) { launchSingleTop = true }
                }
            },
            viewModel = groupViewModel
        )
    }

    composable(
        route = Routes.CHANNEL_FEDERATION,
        arguments = listOf(navArgument("chatId") { type = NavType.StringType })
    ) { entry ->
        val federationChatId = Uri.decode(entry.arguments?.getString("chatId") ?: "")
        com.maodouchat.ui.screen.chatdetail.group.ChannelFederationScreen(
            chatId = federationChatId,
            onBack = { navController.popBackStack() },
        )
    }

    composable(
        route = Routes.CHANNEL_STATS,
        arguments = listOf(navArgument("chatId") { type = NavType.StringType })
    ) { entry ->
        val detailEntry = remember(entry) { navController.getBackStackEntry(Routes.GROUP_DETAIL) }
        val groupViewModel: GroupDetailViewModel = viewModel(detailEntry)
        val statsChatId = Uri.decode(entry.arguments?.getString("chatId") ?: "")
        com.maodouchat.ui.screen.chatdetail.group.ChannelStatsScreen(
            chatId = statsChatId,
            viewModel = groupViewModel,
            onBack = { navController.popBackStack() },
            onOpenMessage = { messageId ->
                navController.navigate(Routes.chatDetail(statsChatId, messageId)) {
                    popUpTo(Routes.GROUP_DETAIL) { inclusive = true }
                    launchSingleTop = true
                }
            },
        )
    }

    composable(
        route = Routes.GROUP_INVITE,
        arguments = listOf(navArgument("chatId") { type = NavType.StringType })
    ) { entry ->
        val detailEntry = remember(entry) { navController.getBackStackEntry(Routes.GROUP_DETAIL) }
        val groupViewModel: GroupDetailViewModel = viewModel(detailEntry)
        GroupInviteQrScreen(
            onBack = { navController.popBackStack() },
            viewModel = groupViewModel
        )
    }

    composable(
        route = Routes.STARRED_MESSAGES,
        arguments = listOf(
            navArgument("chatId") {
                type = NavType.StringType
                nullable = true
                defaultValue = null
            }
        )
    ) {
        StarredMessagesScreen(
            onBack = { navController.popBackStack() },
            onOpenMessage = { chatId, messageId ->
                navController.navigate(Routes.chatDetail(chatId, messageId)) {
                    launchSingleTop = true
                }
            }
        )
    }

    composable(
        route = Routes.AI_TASKS,
        arguments = listOf(navArgument("chatId") { type = NavType.StringType })
    ) {
        AiTasksScreen(onBack = { navController.popBackStack() })
    }

    composable(
        route = Routes.MEDIA_CENTER,
        arguments = listOf(navArgument("chatId") { type = NavType.StringType })
    ) { entry ->
        val chatId = Uri.decode(entry.arguments?.getString("chatId") ?: "")
        MediaCenterScreen(
            onBack = { navController.popBackStack() },
            onOpenMessage = { messageId ->
                navController.navigate(Routes.chatDetail(chatId, messageId)) {
                    popUpTo(Routes.MEDIA_CENTER) { inclusive = true }
                    launchSingleTop = true
                }
            }
        )
    }
}
