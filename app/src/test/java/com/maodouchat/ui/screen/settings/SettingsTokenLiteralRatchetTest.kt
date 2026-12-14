package com.maodouchat.ui.screen.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsTokenLiteralRatchetTest {
    private val repoRoot: File = run {
        var directory: File? = File("").absoluteFile
        while (directory != null && !File(directory, "settings.gradle.kts").exists()) {
            directory = directory.parentFile
        }
        checkNotNull(directory) { "找不到仓库根（含 settings.gradle.kts）" }
    }

    @Test
    fun `settings dp literals stay at the 2026-12-01 ratchet`() {
        val settingsDir = repoRoot.resolve("app/src/main/java")
            .resolve("com/maodouchat/ui/screen/settings")
        val literalPattern = Regex("""\b[0-9]+(?:\.[0-9]+)?\.dp\b""")
        val literalCount = settingsDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sumOf { file ->
                file.readLines().sumOf { line -> literalPattern.findAll(line).count() }
            }

        // 口径：统计 settings/**/*.kt 中所有 numeric dp 出现次数，含注释行，一行多次分别计数。
        // 2026-12-01 W68 收敛：origin/main 基线为 72 处；2026-12-05 再由 10 降至 9 处，
        // 2026-12-14（P1-SEC-03）：下线重复 TOTP 弹窗（220.dp 随文件删除）后 9 → 8 处，
        // 保留的均为无现成等值且语义匹配 token 的一次性尺寸/描边字面量。
        // 只许下调：新增一处硬编码 dp 就会使测试变红。
        assertEquals("settings 硬编码 dp 出现次数只许下调", 8, literalCount)
    }
}
