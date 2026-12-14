package com.maodouchat.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/**
 * P1-UI-05：聊天/弹窗 UI 不得再 import Color.kt 里的静态浅色常量。
 *
 * `OnSurface = #191C1D` / `TextHint = #767C86` 是浅色主题值；深色模式下必须走
 * `MaterialTheme.colorScheme.onSurface` 或 `LocalChatPalette.current.textHint`。
 */
class StaticThemeColorImportTest {

    private val repoRoot = generateSequence(File("").absoluteFile) { it.parentFile }
        .firstOrNull { File(it, "settings.gradle.kts").isFile }
        ?: error("找不到仓库根")
    private val appMain = File(repoRoot, "app/src/main/java")

    private val affectedChatFiles = listOf(
        "com/maodouchat/ui/component/MediaVoiceBubble.kt",
        "com/maodouchat/ui/component/FileMessageRenderer.kt",
        "com/maodouchat/ui/component/MediaLocationStickerBubbles.kt",
        "com/maodouchat/ui/component/TextMessageBubble.kt",
        "com/maodouchat/ui/component/BubbleTimeHelpers.kt",
        "com/maodouchat/ui/screen/chatdetail/ChatSearchBar.kt",
        "com/maodouchat/ui/screen/chatdetail/ChatDetailMessageDialogs.kt",
        "com/maodouchat/ui/screen/chatdetail/ChatDetailSafetyCode.kt",
        "com/maodouchat/ui/screen/chatdetail/ChatDetailReadReceiptsSheet.kt",
        "com/maodouchat/ui/screen/chatdetail/ChatDetailTextAssistDialogs.kt",
        "com/maodouchat/ui/screen/chatdetail/ChatDetailAiSummaryDialogs.kt",
        "com/maodouchat/ui/screen/chatdetail/ChatDetailComposerMessageDialogs.kt",
        "com/maodouchat/ui/screen/chatdetail/ChatDetailComposerTimingDialogs.kt",
        "com/maodouchat/ui/screen/chatdetail/ChatDetailContactCards.kt",
        "com/maodouchat/ui/screen/chatdetail/ChatDetailScheduleDialogs.kt",
    )

    @Test
    fun `affected chat ui files do not import static light colors`() {
        val offenders = affectedChatFiles.filter { relative ->
            val text = File(appMain, relative).readText()
            text.contains("com.maodouchat.ui.theme.OnSurface") ||
                text.contains("com.maodouchat.ui.theme.TextHint")
        }
        assertEquals(emptyList<String>(), offenders)
    }

    @Test
    fun `no ui source imports static OnSurface or TextHint`() {
        val offenders = File(appMain, "com/maodouchat/ui").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { file ->
                val text = file.readText()
                text.contains("import com.maodouchat.ui.theme.OnSurface") ||
                    text.contains("import com.maodouchat.ui.theme.TextHint")
            }
            .map { it.relativeTo(repoRoot).path.replace('\\', '/') }
            .toList()
        assertEquals(emptyList<String>(), offenders)
    }

    @Test
    fun `avatar and adaptive divider use color scheme`() {
        val avatar = File(appMain, "com/maodouchat/ui/component/Avatar.kt").readText()
        assertFalse(avatar.contains("import com.maodouchat.ui.theme.Surface"))

        val adaptive = File(appMain, "com/maodouchat/ui/layout/AdaptiveLayout.kt").readText()
        assertFalse(adaptive.contains("import com.maodouchat.ui.theme.Divider"))
    }
}
