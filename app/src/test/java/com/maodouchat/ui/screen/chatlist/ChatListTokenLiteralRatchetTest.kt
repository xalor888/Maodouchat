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

        // 口径：统计 chatlist/**/*.kt 中所有 numeric dp 出现次数（含注释行）；
        // 2026-12-05 token 收敛：通知行 44、公告弹窗 320、快捷菜单 220/18
        // 收进 MaodouDesign（18 → 14），其余字面量保持 W77 定稿。
        // This is an "only down" ratchet: the count must stay equal, and only a
        // future cleanup may lower it. Adding one literal turns this red.
        assertEquals("chatlist 硬编码 dp 出现次数只许下调", 14, literalCount)
    }
}
