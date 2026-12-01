package com.maodouchat.ui.screen.groupplay

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class GroupplayTokenLiteralRatchetTest {
    private val repoRoot: File = run {
        var directory: File? = File("").absoluteFile
        while (directory != null && !File(directory, "settings.gradle.kts").exists()) {
            directory = directory.parentFile
        }
        checkNotNull(directory) { "找不到仓库根（含 settings.gradle.kts）" }
    }

    @Test
    fun `groupplay dp literals stay at the 2026-12-01 ratchet`() {
        val groupplayDir = repoRoot.resolve("app/src/main/java")
            .resolve("com/maodouchat/ui/screen/groupplay")
        val literalPattern = Regex("""\b\d+(?:\.\d+)?\.dp\b""")
        val literalCount = groupplayDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sumOf { file ->
                file.readLines().sumOf { line -> literalPattern.findAll(line).count() }
            }

        // 口径：统计 groupplay/**/*.kt 中所有 numeric dp 出现次数（含注释行；同一行可多次）。
        // 2026-12-01 W71 收敛后实测为 7：等值 token 缺失或类别不匹配时保留字面量。
        // This is an "only down" ratchet: a future cleanup may lower the constant,
        // while adding one literal turns this red.
        assertEquals("groupplay 硬编码 dp 出现次数只许下调", 7, literalCount)
    }
}
