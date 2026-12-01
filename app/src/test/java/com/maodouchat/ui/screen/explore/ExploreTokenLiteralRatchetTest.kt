package com.maodouchat.ui.screen.explore

import com.maodouchat.ui.theme.MaodouDesign
import java.io.File
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExploreTokenLiteralRatchetTest {
    private val repoRoot: File = run {
        var directory: File? = File("").absoluteFile
        while (directory != null && !File(directory, "settings.gradle.kts").exists()) {
            directory = directory.parentFile
        }
        checkNotNull(directory) { "找不到仓库根（含 settings.gradle.kts）" }
    }

    @Test
    fun `explore dp literals stay at or below the 2026-12-01 ratchet`() {
        val exploreDir = repoRoot.resolve("app/src/main/java").resolve("com/maodouchat/ui/screen/explore")
        val literalCount = exploreDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sumOf { file -> Regex("""\b\d+(?:\.\d+)?\.dp\b""").let { pattern -> file.readLines().count(pattern::containsMatchIn) } }

        // 2026-12-01 W50 收敛：origin/main 基线为 244 处（逐文件 grep 实测），本批收敛后为 23 处（按 grep 的含字面量行计数）。
        // 该棘轮值只许后续继续下调，不许上调。
        assertTrue("explore 硬编码 dp 为 $literalCount，棘轮上限是 23（当前值）", literalCount == 23)
    }

    @Test
    fun `core MaodouDesign token values remain unchanged`() {
        assertEquals(16.dp, MaodouDesign.Spacing.lg)
        assertEquals(12.dp, MaodouDesign.Spacing.md)
        assertEquals(48.dp, MaodouDesign.Size.minTouchTarget)
    }
}
