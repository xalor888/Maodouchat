package com.maodouchat.ui.navigation

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * P0-12 回归门禁：来电路由必须固定 entry 快照，且退出/返回由生命周期门控处理。
 *
 * 旧实现每次重组直接 `peekPending()`；接听后 consumePending 会让下一次重组读到 null，
 * 随即 pop 并销毁 CallViewModel，把刚接通的通话挂断。
 */
class CallAcceptRouteSourceTest {

    private val repoRoot: File = run {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        checkNotNull(dir) { "找不到仓库根（含 settings.gradle.kts）" }
    }

    private fun read(relativePath: String): String = File(repoRoot, relativePath).readText()

    @Test
    fun incomingRouteSnapshotsPendingCallForTheEntryLifetime() {
        val source = read("app/src/main/java/com/maodouchat/ui/navigation/CallNavigation.kt")
        assertTrue(
            source.contains("remember(entryId)"),
            "IncomingCallRoute 必须用 remember(entryId) 固定本次路由的来电快照",
        )
        assertTrue(
            source.contains("IncomingCallExitGuard"),
            "来电页退出必须经过幂等的 IncomingCallExitGuard",
        )
        assertTrue(source.contains("BackHandler"), "来电页必须显式处理返回键")
    }

    @Test
    fun navDestinationPassesStableEntryId() {
        val source = read("app/src/main/java/com/maodouchat/navigation/CallDestinations.kt")
        assertTrue(
            Regex("""entryId\s*=\s*\w+\.id""").containsMatchIn(source),
            "CallDestinations 必须把 NavBackStackEntry.id 传给来电路由",
        )
    }

    @Test
    fun idleOnlyExitIsGuarded() {
        val source = read("app/src/main/java/com/maodouchat/ui/navigation/CallNavigation.kt")
        assertTrue(
            source.contains("CallState.IDLE") && source.contains("pendingAccept"),
            "只有 IDLE 且无待接听时才允许自动 pop",
        )
        assertTrue(
            source.contains("rejectIncomingCall") &&
                source.contains("CallState.CALLING, CallState.CONNECTED -> Unit"),
            "响铃中返回键应走拒接路径，接通中返回不得 pop",
        )
    }
}
