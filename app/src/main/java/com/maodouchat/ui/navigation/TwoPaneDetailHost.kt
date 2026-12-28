package com.maodouchat.ui.navigation

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.maodouchat.R
import com.maodouchat.core.model.EmptyStateType
import com.maodouchat.core.model.ThemeFamily
import com.maodouchat.navigation.Routes
import com.maodouchat.ui.component.EmptyState
import com.maodouchat.ui.screen.chatdetail.ChatDetailScreen

/**
 * 双栏「详情」宿主，全应用唯一的一套宽屏详情实现。
 *
 * - [TwoPaneDetailHost]：一个嵌套 `NavHost`，起点是空态占位，
 *   点开会话时导航到 `Routes.CHAT_DETAIL_TWO_PANE`；
 * - [ChatDetailPaneContent]：会话详情本体（气泡配色 + `ChatDetailScreen`），
 *   顶层 `CHAT_DETAIL` 目的地与双栏右栏共用同一份实现。
 *
 * 嵌套 `NavHost` 由调用方创建并持有（`rememberNavController()`），
 * 这样宽度分级切换 / Tab 切换都不会重建它，旋转屏幕不丢聊天位置。
 */

/** 双栏「详情」嵌套图内部路由（不进入顶层 NavHost）。 */
internal object TwoPaneDetailRoute {
    const val EMPTY = "detail_empty"
}

/**
 * 双栏右栏：嵌套 NavHost + 空态占位。
 *
 * @param detailNavController 详情嵌套图控制器（必须由调用方长期持有）。
 * @param parentNavController 顶层 NavHost（用于跳转到顶层专属页面，如资料页、通话页）。
 * @param chatPane 会话详情内容（默认是 [ChatDetailPaneContent]）。
 *   单测用它塞一个替身，避免 JVM 测试把整条会话详情链路（网络 / 会话）拉起来。
 */
@Composable
internal fun TwoPaneDetailHost(
    detailNavController: NavHostController,
    parentNavController: NavHostController,
    modifier: Modifier = Modifier,
    chatPane: (@Composable (String) -> Unit)? = null,
) {
    NavHost(
        navController = detailNavController,
        startDestination = TwoPaneDetailRoute.EMPTY,
        modifier = modifier.fillMaxSize(),
    ) {
        composable(TwoPaneDetailRoute.EMPTY) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                EmptyState(
                    title = stringResource(R.string.two_pane_empty_title),
                    subtitle = stringResource(R.string.two_pane_empty_hint),
                    type = EmptyStateType.CHAT_LIST,
                )
            }
        }
        composable(
            route = Routes.CHAT_DETAIL_TWO_PANE,
            arguments = listOf(
                navArgument("chatId") { type = NavType.StringType },
                navArgument("messageId") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("topicId") { type = NavType.StringType; nullable = true; defaultValue = null },
            ),
        ) { entry ->
            val chatId = Uri.decode(entry.arguments?.getString("chatId") ?: "")
            if (chatId.isNotBlank()) {
                val pane = chatPane
                if (pane != null) {
                    pane(chatId)
                } else {
                    ChatDetailPaneContent(
                        chatId = chatId,
                        onBack = { detailNavController.popBackStack() },
                        onVoiceCall = { contactId, contactName ->
                            parentNavController.navigate(Routes.call(contactId, contactName, "AUDIO")) {
                                launchSingleTop = true
                            }
                        },
                        onVideoCall = { contactId, contactName ->
                            parentNavController.navigate(Routes.call(contactId, contactName, "VIDEO")) {
                                launchSingleTop = true
                            }
                        },
                        onOpenSecretChat = { secretChatId ->
                            detailNavController.navigateToTwoPaneChat(secretChatId)
                        },
                        onOpenGroupDetail = { id ->
                            parentNavController.navigate(Routes.groupDetail(id)) { launchSingleTop = true }
                        },
                        onOpenStarredMessages = { id ->
                            parentNavController.navigate(Routes.starredMessages(id)) { launchSingleTop = true }
                        },
                        onOpenMediaCenter = { id ->
                            parentNavController.navigate(Routes.mediaCenter(id)) { launchSingleTop = true }
                        },
                        onOpenAiTasks = { id ->
                            parentNavController.navigate(Routes.aiTasks(id)) { launchSingleTop = true }
                        },
                        onOpenGroupPoll = { id ->
                            parentNavController.navigate(Routes.groupPoll(id)) { launchSingleTop = true }
                        },
                        onOpenGroupCheckin = { id ->
                            parentNavController.navigate(Routes.groupCheckin(id)) { launchSingleTop = true }
                        },
                        onOpenGroupChain = { id ->
                            parentNavController.navigate(Routes.groupChain(id)) { launchSingleTop = true }
                        },
                        onOpenGroupPk = { id ->
                            parentNavController.navigate(Routes.groupPk(id)) { launchSingleTop = true }
                        },
                        onOpenProfile = { userId ->
                            parentNavController.navigate(Routes.authorProfile(userId)) { launchSingleTop = true }
                        },
                        onOpenCallHistory = {
                            parentNavController.navigate(Routes.CALL_HISTORY) { launchSingleTop = true }
                        },
                    )
                }
            }
        }
    }
}

/**
 * 会话详情本体，顶层 `CHAT_DETAIL` 目的地与双栏右栏共用。
 *
 * 气泡配色（自定义气泡色 / 形状）在这里统一解析，两个入口看到的样式完全一致。
 */
@Composable
internal fun ChatDetailPaneContent(
    chatId: String,
    onBack: () -> Unit,
    onVoiceCall: (String, String) -> Unit = { _, _ -> },
    onVideoCall: (String, String) -> Unit = { _, _ -> },
    onOpenSecretChat: (String) -> Unit = {},
    onOpenGroupDetail: (String) -> Unit = {},
    onOpenStarredMessages: (String) -> Unit = {},
    onOpenMediaCenter: (String) -> Unit = {},
    onOpenAiTasks: (String) -> Unit = {},
    onOpenGroupPoll: (String) -> Unit = {},
    onOpenGroupCheckin: (String) -> Unit = {},
    onOpenGroupChain: (String) -> Unit = {},
    onOpenGroupPk: (String) -> Unit = {},
    onOpenProfile: ((String) -> Unit)? = null,
    onOpenCallHistory: (() -> Unit)? = null,
) {
    val bubbleCtx = LocalContext.current
    val bubbleIsDark = com.maodouchat.ui.theme.LocalDarkTheme.current
    val themeSentSpec = com.maodouchat.ui.theme.LocalSentBubbleSpec.current
    // 外观版本号驱动重算，设置页改气泡色/圆角后返回聊天页即时生效
    val appearanceVersion by com.maodouchat.util.ChatAppearancePreferences.appearanceVersion.collectAsStateWithLifecycle()
    val sentColors = remember(chatId, themeSentSpec, bubbleIsDark, appearanceVersion) {
        val id = com.maodouchat.util.ChatAppearancePreferences.getBubbleColor(bubbleCtx)
        val userColor = if (bubbleIsDark) com.maodouchat.theme.ChatBubbleColorPalette.dark(id)
        else com.maodouchat.theme.ChatBubbleColorPalette.light(id)
        val customized = com.maodouchat.util.ChatAppearancePreferences.hasCustomBubbleColor(bubbleCtx)
        com.maodouchat.ui.theme.resolveSentBubble(themeSentSpec, customized, userColor)
    }
    val themeFamilyPref by com.maodouchat.util.ThemePreferences.family.collectAsStateWithLifecycle()
    val themeFamily = ThemeFamily.normalize(themeFamilyPref)
    val bubbleShapes = remember(chatId, appearanceVersion, themeFamily) {
        com.maodouchat.ui.theme.bubbleShapesFor(
            com.maodouchat.util.ChatAppearancePreferences.getBubbleShape(bubbleCtx),
            themeFamily,
        )
    }
    androidx.compose.runtime.CompositionLocalProvider(
        com.maodouchat.ui.theme.LocalChatBubbleColor provides sentColors.bubble,
        com.maodouchat.ui.theme.LocalSentBubbleContent provides sentColors.content,
        com.maodouchat.ui.theme.LocalSentBubbleContentSecondary provides sentColors.contentSecondary,
        com.maodouchat.ui.theme.LocalBubbleShapes provides bubbleShapes,
    ) {
        ChatDetailScreen(
            onBack = onBack,
            onVoiceCall = onVoiceCall,
            onVideoCall = onVideoCall,
            onOpenSecretChat = onOpenSecretChat,
            onOpenGroupDetail = onOpenGroupDetail,
            onOpenStarredMessages = onOpenStarredMessages,
            onOpenMediaCenter = onOpenMediaCenter,
            onOpenAiTasks = onOpenAiTasks,
            onOpenGroupPoll = onOpenGroupPoll,
            onOpenGroupCheckin = onOpenGroupCheckin,
            onOpenGroupChain = onOpenGroupChain,
            onOpenGroupPk = onOpenGroupPk,
            onOpenProfile = onOpenProfile,
            onOpenCallHistory = onOpenCallHistory,
        )
    }
}
