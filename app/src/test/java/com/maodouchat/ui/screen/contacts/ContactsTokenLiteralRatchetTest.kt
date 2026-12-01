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
    fun `contacts dp literals stay at the 2026-12-01 ratchet`() {
        val contactsDir = repoRoot.resolve("app/src/main/java")
            .resolve("com/maodouchat/ui/screen/contacts")
        val literalPattern = Regex("""\b[0-9]+(?:\.[0-9]+)?\.dp\b""")
        val literalCount = contactsDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sumOf { file -> literalPattern.findAll(file.readText()).count() }

        // 2026-12-01 W77 收敛：numeric dp 全文计数。本批保留 4 处单次/特殊用途字面量。
        // 口径为 contacts/**/*.kt 全文计数，
        // only down：只许下调，新增 +1 就红。
        assertEquals(4, literalCount, "contacts 硬编码 dp 只许下调：实际=$literalCount，棘轮=4")
    }
}
