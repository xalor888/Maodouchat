package com.maodouchat.ui.screen.login

import java.io.File
import org.junit.Test
import kotlin.test.assertEquals

class LoginLockTokenLiteralRatchetTest {
    private val repoRoot: File = run {
        var directory: File? = File("").absoluteFile
        while (directory != null && !File(directory, "settings.gradle.kts").exists()) {
            directory = directory.parentFile
        }
        checkNotNull(directory) { "找不到仓库根（含 settings.gradle.kts）" }
    }

    @Test
    fun `login and lock dp literals stay at or below the 2026-12-01 ratchet`() {
        val scopedDirs = listOf(
            repoRoot.resolve("app/src/main/java/com/maodouchat/ui/screen/login"),
            repoRoot.resolve("app/src/main/java/com/maodouchat/ui/screen/lock"),
        )
        val literalPattern = Regex("""\b[0-9]+(?:\.[0-9]+)?\.dp\b""")
        val literalCount = scopedDirs.sumOf { directory ->
            directory.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .sumOf { file -> literalPattern.findAll(file.readText()).count() }
        }

        // 口径：统计 login/**/*.kt 和 lock/**/*.kt 全文中的 numeric dp 出现次数；
        // 逐文件全文匹配 `\b\d+(\.\d+)?\.dp\b`，一行多次分别计数，也计入注释与字符串。
        // 2026-12-01 W72 收敛：origin/main 基线 81 处；#2388 后 85 处，本批替换 42 处、
        // 其中 3 处被 #2388 覆盖，按本分支实测 6 处。
        // 只许下调：新增 +1 就红。
        assertEquals(6, literalCount, "login/lock 硬编码 dp 只许下调：实际=$literalCount，棘轮=6")
    }
}
