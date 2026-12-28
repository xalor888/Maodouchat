package com.maodouchat.domain.conversation

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class ChatTopicPolicyStructureTest {

    @Test
    fun `chat topic policy facade delegates to internal sibling helpers`() {
        val facade = locate("src/main/kotlin/com/maodouchat/domain/conversation/ChatTopicPolicy.kt").readText()
        val helpers = listOf(
            "ChatTopicNormalization",
            "ChatTopicPermissions",
            "ChatTopicMutations",
            "ChatTopicMessageResolution",
            "ChatTopicReadStatePolicy",
            "ChatTopicSummaryPolicy",
        )
        helpers.forEach { helper ->
            val helperSource = locate("src/main/kotlin/com/maodouchat/domain/conversation/$helper.kt").readText()
            assertTrue(
                helperSource.contains("internal object $helper"),
                "$helper.kt must remain an internal object",
            )
            assertTrue(
                facade.contains("$helper."),
                "ChatTopicPolicy.kt must delegate to $helper",
            )
        }
        val lineCount = facade.lineSequence().count()
        assertTrue(lineCount < 350, "ChatTopicPolicy.kt facade should stay compact, was $lineCount lines")
    }

    @Test
    fun `chat topic policy preserves core constants and icon choices`() {
        assertEquals("💬", ChatTopicPolicy.DEFAULT_ICON_EMOJI)
        assertEquals(32, ChatTopicPolicy.MAX_TITLE_LENGTH)
        assertEquals(50, ChatTopicPolicy.MAX_TOPICS_PER_CHAT)
        assertEquals(2000, ChatTopicPolicy.MAX_ASSIGNMENTS_PER_CHAT)
        assertEquals(8, ChatTopicPolicy.ICON_CHOICES.size)
        assertEquals(ChatTopicPolicy.DEFAULT_ICON_EMOJI, ChatTopicPolicy.ICON_CHOICES.first())
    }

    private fun locate(relative: String): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            File(dir, relative).takeIf { file -> file.isFile }?.let { file -> return file }
            File(dir, "domain/core/$relative").takeIf { file -> file.isFile }?.let { file -> return file }
            dir = dir.parentFile
        }
        throw AssertionError("Source file not found: $relative (user.dir=${System.getProperty("user.dir")})")
    }
}
