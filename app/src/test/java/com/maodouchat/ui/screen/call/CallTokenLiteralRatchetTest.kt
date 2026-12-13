package com.maodouchat.ui.screen.call

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Call screen dp literal ratchet.
 *
 * Counting scope: Kotlin files under `app/src/main/java/com/maodouchat/ui/screen/call`.
 * The regex counts every numeric `dp` occurrence, including matches inside comments and
 * multiple matches on one line. `0.dp` is included; token references such as
 * `MaodouDesign.Spacing.sm` are not. The frozen count may only decrease.
 */
class CallTokenLiteralRatchetTest {

    private val projectRoot: File = run {
        var directory: File? = File("").absoluteFile
        while (directory != null && !File(directory, "settings.gradle.kts").exists()) {
            directory = directory.parentFile
        }
        checkNotNull(directory) { "Could not find repository root (settings.gradle.kts)" }
    }

    private val callDirectory = File(
        projectRoot,
        "app/src/main/java/com/maodouchat/ui/screen/call"
    )

    private val numericDp = Regex("""\b\d+(?:\.\d+)?\.dp\b""")

    // 2026-12-08 第 17 轮：通话页头像 112dp、控制键间距 56dp、标题间距 18dp
    // 分别迁到 Size.callPeerAvatar / Spacing.sectionGap / Spacing.lg，8 → 5。
    private val frozenNumericDpCount = 5

    @Test
    fun `call screen numeric dp literals can only shrink`() {
        assertTrue(callDirectory.isDirectory, "Call screen directory is missing")
        val sourceText = callDirectory.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .joinToString(separator = "\n") { it.readText() }
        val actualCount = numericDp.findAll(sourceText).count()
        assertEquals(
            frozenNumericDpCount,
            actualCount,
            "Call screen numeric dp count grew. Migrate an equal-value MaodouDesign token " +
                "or, if removing literals, lower the frozen count."
        )
    }
}
