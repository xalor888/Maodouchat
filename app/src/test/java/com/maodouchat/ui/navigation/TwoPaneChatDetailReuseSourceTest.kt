package com.maodouchat.ui.navigation

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * P0-23 回归门禁：同路由不同 chatId 必须走非复用导航（popUpTo inclusive），
 * 双栏还要补齐 messageId / onOpenProfile / onOpenCallHistory。
 *
 * 旧实现 `launchSingleTop = true` 会复用栈顶 NavBackStackEntry 的 SavedStateHandle，
 * ChatDetailViewModel 只在 init 读一次 chatId，于是点会话 B 仍显示 A 的消息/发送目标。
 */
class TwoPaneChatDetailReuseSourceTest {

    private val repoRoot: File = run {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        checkNotNull(dir) { "找不到仓库根（含 settings.gradle.kts）" }
    }

    private fun read(relativePath: String): String = File(repoRoot, relativePath).readText()

    @Test
    fun twoPaneRouteCarriesMessageId() {
        val routes = read("app/src/main/java/com/maodouchat/navigation/NavRoutes.kt")
        assertTrue(
            routes.contains("chat_detail_two_pane/{chatId}?messageId={messageId}"),
            "双栏详情路由必须携带可选 messageId，否则从通知/搜索进入会丢定位",
        )
    }

    @Test
    fun twoPaneHostUsesNonReusingNavigationAndForwardsCallbacks() {
        val host = read("app/src/main/java/com/maodouchat/ui/navigation/TwoPaneDetailHost.kt")
        assertTrue(host.contains("navigateToTwoPaneChat"), "双栏切会话必须走 popUpTo inclusive 的非复用导航")
        assertTrue(host.contains("messageId"), "双栏路由必须解析 messageId")
        assertTrue(host.contains("onOpenProfile"), "双栏详情必须转发 onOpenProfile")
        assertTrue(host.contains("onOpenCallHistory"), "双栏详情必须转发 onOpenCallHistory")
    }

    @Test
    fun mainContainerAndTopLevelSecretChatUseReplacingNavigation() {
        val main = read("app/src/main/java/com/maodouchat/ui/navigation/MainContainerRoute.kt")
        assertTrue(main.contains("navigateToTwoPaneChat"), "主容器双栏点会话必须用非复用导航")
        val adaptive = read("app/src/main/java/com/maodouchat/ui/navigation/AdaptiveChatDetailDestination.kt")
        assertTrue(adaptive.contains("navigateToTwoPaneChat"), "宽屏顶层入口切会话必须用非复用导航")
        assertTrue(adaptive.contains("navigateToChatDetailReplacing"), "单聊转密聊必须替换旧路由条目")
    }
}
