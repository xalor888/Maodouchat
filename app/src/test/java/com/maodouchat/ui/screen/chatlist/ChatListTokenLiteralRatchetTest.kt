package com.maodouchat.ui.screen.chatlist

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatListTokenLiteralRatchetTest {
    private val repoRoot: File = run {
        var directory: File? = File("").absoluteFile
        while (directory != null && !File(directory, "settings.gradle.kts").exists()) {
            directory = directory.parentFile
        }
        checkNotNull(directory) { "找不到仓库根（含 settings.gradle.kts）" }
    }

    @Test
    fun `chatlist dp literals stay at the 2026-12-01 ratchet`() {
        val chatlistDir = repoRoot.resolve("app/src/main/java")
            .resolve("com/maodouchat/ui/screen/chatlist")
        val literalPattern = Regex("""\b\d+(?:\.\d+)?\.dp\b""")
        val literalCount = chatlistDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sumOf { file ->
                file.readLines().sumOf { line -> literalPattern.findAll(line).count() }
            }

        // 口径：只统计 chatlist/**/*.kt 中的 numeric dp literal occurrences，
        // 忽略注释中的示例和 `unit.dp` import；2026-12-01 W64 收敛后实测为 35。
        // This is an "only down" ratchet: the count must stay equal, and only a
        // future cleanup may lower it. Adding one literal turns this red.
        assertEquals("chatlist 硬编码 dp 出现次数只许下调", 35, literalCount)
    }
}
