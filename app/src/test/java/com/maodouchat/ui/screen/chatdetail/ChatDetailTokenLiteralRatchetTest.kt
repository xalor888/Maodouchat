package com.maodouchat.ui.screen.chatdetail

import androidx.compose.ui.unit.dp
import com.maodouchat.ui.theme.MaodouDesign
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class ChatDetailTokenLiteralRatchetTest {
    // Ratchet cap: 16 numeric dp literals measured on 2026-12-15 (群管理 5 处裸 dp 收进 MaodouDesign.Group 后 21→16);
    // only decreases are allowed.

    @Test
    fun `chat detail dp literals do not increase from ratchet baseline`() {
        val chatDetailRoot = sequenceOf(
            File("src/main/java/com/maodouchat/ui/screen/chatdetail"),
            File("app/src/main/java/com/maodouchat/ui/screen/chatdetail"),
        ).first { it.isDirectory }
        val literalCount = chatDetailRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sumOf { file -> Regex("\\b\\d+(?:\\.\\d+)?\\.dp\\b").findAll(file.readText()).count() }

        assertEquals(16, literalCount)
    }

    @Test
    fun `required token values remain unchanged`() {
        assertEquals(16.dp, MaodouDesign.Spacing.lg)
        assertEquals(12.dp, MaodouDesign.Spacing.md)
        assertEquals(48.dp, MaodouDesign.Size.minTouchTarget)
    }
}
