package com.maodouchat.security.totp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P1-SEC-03：TOTP 只能有一个 UI 入口，且所有动作经 TotpSettingsController → TotpCoordinator。
 *
 * 旧的双入口（SettingsTotpSection + TotpSetupDialog）各自直连 TotpNetworkRepository，
 * 状态互不同步；这里把「重复入口已下线、剩余入口不绕 coordinator」钉成架构约束。
 */
class TotpSettingsArchitectureTest {

    private val repoRoot = generateSequence(File("").absoluteFile) { it.parentFile }
        .firstOrNull { File(it, "settings.gradle.kts").isFile }
        ?: error("找不到仓库根")
    private val appMain = File(repoRoot, "app/src/main/java")
    private val settings = File(appMain, "com/maodouchat/ui/screen/settings")

    @Test
    fun `totp has one ui entry backed by coordinator`() {
        val screen = File(settings, "SettingsAccountSecurityScreen.kt").readText()
        assertFalse("旧 TOTP 弹窗入口必须下线", screen.contains("TotpSetupDialog"))
        assertFalse("旧的弹窗开关状态必须删除", screen.contains("showTotpSetupDialog"))
        assertFalse("账号安全页不应再挂第二个 TOTP 标题入口", screen.contains("R.string.settings_two_factor"))
        assertEquals(
            "账号安全页只能有一个 TOTP section 入口",
            1,
            Regex("""SettingsTotpSection\(""").findAll(screen).count(),
        )

        assertFalse(
            "重复的 SettingsTotpDialog.kt 必须删除",
            File(settings, "SettingsTotpDialog.kt").exists(),
        )

        val section = File(settings, "SettingsTotpSection.kt").readText()
        assertTrue("TOTP section 必须经统一控制器", section.contains("TotpSettingsController"))
        assertTrue("禁用 2FA 必须走控制器的 disable 编排", section.contains("controller.disable("))
        assertFalse("TOTP section 不得绕过控制器直调 coordinator.disable", section.contains("coordinator.disable("))
        assertFalse("TOTP section 不得直连旧 repository", section.contains("TotpNetworkRepository"))

        val controller = File(appMain, "com/maodouchat/security/totp/TotpSettingsController.kt").readText()
        assertTrue("控制器必须落到 TotpCoordinator", controller.contains("TotpCoordinator"))
    }

    @Test
    fun `no ui file writes clipboard directly`() {
        val offenders = appMain.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { it.path.contains("/ui/") }
            .filter { file ->
                val text = file.readText()
                text.contains("setPrimaryClip(") || text.contains("LocalClipboardManager")
            }
            .map { it.relativeTo(repoRoot).path.replace('\\', '/') }
            .toList()

        assertEquals(emptyList<String>(), offenders)
    }

    @Test
    fun `sensitive copy sites use the wrapper`() {
        listOf(
            "ui/screen/settings/SettingsTotpSection.kt",
            "ui/screen/settings/DeveloperBotsScreen.kt",
            "ui/screen/chatdetail/ChatDetailSafetyCode.kt",
            "ui/screen/chatdetail/group/GroupInviteQrScreen.kt",
        ).forEach { relative ->
            val text = File(appMain, "com/maodouchat/$relative").readText()
            assertTrue(
                "$relative 的敏感复制必须走 SensitiveClipboard.copySensitive",
                text.contains("SensitiveClipboard.copySensitive"),
            )
        }
    }
}
