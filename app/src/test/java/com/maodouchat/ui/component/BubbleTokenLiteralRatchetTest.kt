package com.maodouchat.ui.component

import java.io.File
import kotlin.test.assertEquals
import org.junit.Test

class BubbleTokenLiteralRatchetTest {
    private val repoRoot: File = run {
        var directory: File? = File("").absoluteFile
        while (directory != null && !File(directory, "settings.gradle.kts").exists()) {
            directory = directory.parentFile
        }
        checkNotNull(directory) { "找不到仓库根（含 settings.gradle.kts）" }
    }

    @Test
    fun `bubble dp literals stay at or below the 2026-12-01 ratchet`() {
        val componentDir = repoRoot.resolve("app/src/main/java")
            .resolve("com/maodouchat/ui/component")
        val literalPattern = Regex("""\b\d+(?:\.\d+)?\.dp\b""")
        val literalCount = listOf(
            "MediaVoiceBubble.kt",
            "TextMessageBubble.kt",
            "MediaImageVideoBubbles.kt",
            "UnifiedBubbleChrome.kt",
            "MediaVideoBubble.kt",
            "FileMessageRenderer.kt",
        ).sumOf { fileName ->
            literalPattern.findAll(componentDir.resolve(fileName).readText()).count()
        }

        // 口径：统计六个消息气泡文件中的 numeric dp 出现次数（含注释与字符串）。
        // 2026-12-01 W66：origin/main 迁移前基线为 162 处；本批收敛后实测 5 处。
        // 保留项：语音气泡 28dp 波形容器高、20dp 进度条高、8dp 未读点；
        // 240dp 语音容器宽已收进 MaodouDesign.Size.voiceBubbleWidth（2026-12-07 本轮）。
        // 2026-12-15：TextMessageBubble 条件缩进的 0dp 改用 MaodouDesign.Elevation.none（4 → 3）。
        // 第十三轮：TextMessageBubble 条件缩进改用 MaodouDesign.Spacing.none，计数保持 3。
        assertEquals(3, literalCount, "bubble 硬编码 dp 只许下调：实际=$literalCount，棘轮=3")
    }
}
