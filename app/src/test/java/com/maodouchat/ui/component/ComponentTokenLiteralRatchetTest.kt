package com.maodouchat.ui.component

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class ComponentTokenLiteralRatchetTest {
    private val repoRoot: File = run {
        var directory: File? = File("").absoluteFile
        while (directory != null && !File(directory, "settings.gradle.kts").exists()) {
            directory = directory.parentFile
        }
        checkNotNull(directory) { "找不到仓库根（含 settings.gradle.kts）" }
    }

    @Test
    fun `component dp literals stay at the 2026-12-01 ratchet`() {
        val componentDir = repoRoot.resolve("app/src/main/java")
            .resolve("com/maodouchat/ui/component")
        val excludedFiles = setOf(
            "MediaVoiceBubble.kt",
            "TextMessageBubble.kt",
            "MediaImageVideoBubbles.kt",
            "UnifiedBubbleChrome.kt",
            "MediaVideoBubble.kt",
            "FileMessageRenderer.kt",
        )
        val literalPattern = Regex("""\b\d+(?:\.\d+)?\.dp\b""")
        val literalCount = componentDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { !it.relativeTo(componentDir).toString().startsWith("mochi/") }
            .filter { it.parentFile == componentDir && it.name !in excludedFiles || it.parentFile != componentDir }
            .sumOf { file ->
                file.readLines().sumOf { line -> literalPattern.findAll(line).count() }
            }

        // 口径：统计 ui/component/**/*.kt 中所有 numeric dp 出现次数（含注释行，
        // 一行多次分别计数）；排除 mochi/** 与并行气泡任务负责的 6 个文件。
        // 2026-12-05：AvatarSize.CHAT_LIST 的 52dp 注释/代码收进
        // MaodouDesign.Size.chatListAvatar（100 → 97）。新增或回升任一处都会红；后续清理必须
        // 先降低实测值，再同步下调该棘轮值。
        // 2026-12-08：Avatar.kt 两处 KDoc 里的「56.dp / 44.dp / 135.dp」改成不带点的
        // 「56dp / 44dp / 135dp」，实测 97 → 96，棘轮同步收紧（只降不升）。
        // 2026-12-21：Avatar 无限脉冲修复删掉两块静态 dp 后，实测 96 → 95。
        assertEquals("component 硬编码 dp 出现次数只许下调", 95, literalCount)
    }
}
