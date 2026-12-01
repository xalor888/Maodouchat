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
    fun `explore dp literals stay at the 2026-12-01 ratchet`() {
        val exploreDir = repoRoot.resolve("app/src/main/java").resolve("com/maodouchat/ui/screen/explore")
        val literalCount = exploreDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sumOf { file -> Regex("""\b\d+(?:\.\d+)?\.dp\b""").let { pattern -> file.readText().let { text -> pattern.findAll(text).count() } } }

        // 口径：explore/**/*.kt 中 numeric dp 出现次数（含注释行），与 chatdetail/chatlist/contacts 一致。
        // 2026-12-01 W77 定稿实测 16：保留的均为单次使用/语义特有值，新增只许下降。
        assertEquals("explore 硬编码 dp 出现次数只许下调", 16, literalCount)
    }

    @Test
    fun `core MaodouDesign token values remain unchanged`() {
        assertEquals(16.dp, MaodouDesign.Spacing.lg)
        assertEquals(12.dp, MaodouDesign.Spacing.md)
        assertEquals(48.dp, MaodouDesign.Size.minTouchTarget)
    }
}
