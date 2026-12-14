package com.maodouchat.ui.screen.chatdetail

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P0-02：PIN 输入表面的 FLAG_SECURE 必须由 `ChatLockGate` 自己兜底。
 *
 * 修复前只有 `ChatDetailWindowPrivacyEffects` 在 ChatDetail 路由里调用
 * `notifyChatLockSurfaceChanged`；MediaCenter / AiTasks / Starred 里的 ChatLockGate 没有接线，
 * PIN 页面可直接被截屏/录屏。修复后调用下沉到 ChatLockGate，任何宿主页面都自动受保护。
 */
class ChatLockGateSurfaceP0Test {

    private val repoRoot: File = run {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        checkNotNull(dir) { "找不到仓库根（含 settings.gradle.kts）" }
    }

    private fun source(relative: String): String = File(repoRoot, relative).readText()

    @Test
    fun `chat lock gate itself notifies the window privacy controller`() {
        val gate = source("app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatLockGate.kt")
        assertTrue(
            "ChatLockGate 必须在进入时调用 notifyChatLockSurfaceChanged(true)",
            gate.contains("notifyChatLockSurfaceChanged(true)"),
        )
        assertTrue(
            "ChatLockGate 必须在退出时调用 notifyChatLockSurfaceChanged(false)",
            gate.contains("notifyChatLockSurfaceChanged(false)"),
        )
    }

    @Test
    fun `chat detail effects no longer duplicate the chat lock notification`() {
        val effects = source("app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailWindowPrivacyEffects.kt")
        assertFalse(
            "notifyChatLockSurfaceChanged 已下沉到 ChatLockGate，ChatDetailWindowPrivacyEffects 不得重复调用",
            effects.contains("notifyChatLockSurfaceChanged"),
        )
    }
}
