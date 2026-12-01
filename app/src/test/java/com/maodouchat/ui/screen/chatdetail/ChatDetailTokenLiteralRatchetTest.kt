package com.maodouchat.ui.screen.chatdetail

import androidx.compose.ui.unit.dp
import com.maodouchat.ui.theme.MaodouDesign
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class ChatDetailTokenLiteralRatchetTest {
    // Ratchet baseline: 242 numeric dp literals on origin/main; the remaining 1 is the excluded ChatDetailDateSeparator.kt.

    @Test
    fun `chat detail dp literals do not increase from ratchet baseline`() {
        val chatDetailRoot = sequenceOf(
            File("src/main/java/com/maodouchat/ui/screen/chatdetail"),
            File("app/src/main/java/com/maodouchat/ui/screen/chatdetail"),
        ).first { it.isDirectory }
        val literalCount = chatDetailRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sumOf { file -> Regex("\\b\\d+(?:\\.\\d+)?\\.dp\\b").findAll(file.readText()).count() }

        assertEquals(1, literalCount)
    }

    @Test
    fun `required token values remain unchanged`() {
        assertEquals(16.dp, MaodouDesign.Spacing.lg)
        assertEquals(12.dp, MaodouDesign.Spacing.md)
        assertEquals(48.dp, MaodouDesign.Size.minTouchTarget)
    }
}
