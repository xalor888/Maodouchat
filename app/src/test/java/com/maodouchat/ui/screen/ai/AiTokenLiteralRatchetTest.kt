package com.maodouchat.ui.screen.ai

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class AiTokenLiteralRatchetTest {
    private val repoRoot: File = run {
        var directory: File? = File("").absoluteFile
        while (directory != null && !File(directory, "settings.gradle.kts").exists()) {
            directory = directory.parentFile
        }
        checkNotNull(directory) { "找不到仓库根（含 settings.gradle.kts）" }
    }

    @Test
    fun `ai dp literals stay at the 2026-12-01 ratchet`() {
        val aiDir = repoRoot.resolve("app/src/main/java")
            .resolve("com/maodouchat/ui/screen/ai")
        val literalPattern = Regex("""\b\d+(?:\.\d+)?\.dp\b""")
        val literalCount = aiDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sumOf { file -> literalPattern.findAll(file.readText()).count() }

        // 口径：统计 ui/screen/ai/**/*.kt 全文中的 numeric dp 出现次数，
        // 包含注释行；一行里出现多次按多次计。
        // 2026-12-01 W67 迁移后实测 8 处；只许下调，新增一处即红。
        assertEquals(8, literalCount, "ai 硬编码 dp 出现次数只许下调：实际=$literalCount，棘轮=8")
    }
}
