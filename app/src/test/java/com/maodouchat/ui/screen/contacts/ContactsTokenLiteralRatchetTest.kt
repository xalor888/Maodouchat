package com.maodouchat.ui.screen.contacts

import java.io.File
import org.junit.Test
import kotlin.test.assertEquals

class ContactsTokenLiteralRatchetTest {
    private val repoRoot: File = run {
        var directory: File? = File("").absoluteFile
        while (directory != null && !File(directory, "settings.gradle.kts").exists()) {
            directory = directory.parentFile
        }
        checkNotNull(directory) { "找不到仓库根（含 settings.gradle.kts）" }
    }

    @Test
    fun `contacts dp literals stay at or below the 2026-12-01 ratchet`() {
        val contactsDir = repoRoot.resolve("app/src/main/java")
            .resolve("com/maodouchat/ui/screen/contacts")
        val literalPattern = Regex("""\b[0-9]+(?:\.[0-9]+)?\.dp\b""")
        val literalCount = contactsDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sumOf { file -> literalPattern.findAll(file.readText()).count() }

        // 2026-12-01 W61/W64 收敛：origin/main 基线为 185 处 numeric dp（按 `\b\d+(\.\d+)?\.dp\b` 全文匹配实测）。
        // 本批收敛后保留 20 处非通用尺寸字面量（无等值 token 或仅一次使用）。口径为 contacts/**/*.kt 全文计数，
        // only down：只许下调，新增 +1 就红。
        assertEquals(20, literalCount, "contacts 硬编码 dp 只许下调：实际=$literalCount，棘轮=20")
    }
}
