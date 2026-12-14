package com.maodouchat.feature.matrix

import com.maodouchat.feature.matrix.domain.MatrixAiPolicy
import com.maodouchat.feature.matrix.domain.MatrixMessage
import com.maodouchat.feature.matrix.domain.MatrixMessageKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MatrixAiPolicyTest {

    @Test
    fun `context keeps only usable messages and respects the limit`() {
        val messages = listOf(
            message("\$a", "one"),
            message("\$b", " "),
            message("\$c", "three", failed = true),
            message("\$d", "four", kind = MatrixMessageKind.ENCRYPTED),
            message("\$e", "five"),
        )

        assertEquals(listOf("\$a", "\$e"), MatrixAiPolicy.contextMessages(messages).map { it.eventId })
        assertEquals(listOf("\$e"), MatrixAiPolicy.contextMessages(messages, limit = 1).map { it.eventId })
    }

    @Test
    fun `media placeholders are not sent to the model`() {
        val messages = listOf(
            message("\$text", "real text"),
            message("\$notice", "notice text", kind = MatrixMessageKind.NOTICE),
            message("\$image", "[图片]", kind = MatrixMessageKind.IMAGE),
            message("\$file", "report.pdf", kind = MatrixMessageKind.FILE),
            message("\$other", "[不支持的消息]", kind = MatrixMessageKind.OTHER),
        )

        assertEquals(
            listOf("\$text", "\$notice"),
            MatrixAiPolicy.contextMessages(messages).map { it.eventId },
        )
    }

    @Test
    fun `anchor stops the context at the selected message`() {
        val messages = (1..5).map { message("\$$it", "body $it") }
        val context = MatrixAiPolicy.contextMessages(messages, anchorEventId = "\$3")
        assertEquals(listOf("\$1", "\$2", "\$3"), context.map { it.eventId })
    }

    @Test
    fun `unknown anchor falls back to the newest messages`() {
        val messages = (1..3).map { message("\$$it", "body $it") }
        assertEquals(
            listOf("\$1", "\$2", "\$3"),
            MatrixAiPolicy.contextMessages(messages, anchorEventId = "\$missing").map { it.eventId },
        )
    }

    @Test
    fun `suggestions are de-bulleted deduped and capped`() {
        val cleaned = MatrixAiPolicy.cleanSuggestions(
            listOf(
                "1. Sounds good",
                "- Sounds good",
                "* 明天见",
                "\"第三条\"",
                "",
                "4) fourth",
            ),
        )
        assertEquals(listOf("Sounds good", "明天见", "第三条"), cleaned)
    }

    @Test
    fun `blank model output is surfaced as null not as success text`() {
        assertNull(MatrixAiPolicy.nonBlankResult("   "))
        assertNull(MatrixAiPolicy.nonBlankResult(null))
        assertEquals("summary", MatrixAiPolicy.nonBlankResult(" summary "))
    }

    @Test
    fun `translation target follows the app language`() {
        assertEquals("English", MatrixAiPolicy.translateTargetFor("en"))
        assertEquals("中文", MatrixAiPolicy.translateTargetFor("zh"))
        assertEquals("中文", MatrixAiPolicy.translateTargetFor("system"))
    }

    @Test
    fun `prompt text is truncated without touching small messages`() {
        val long = "x".repeat(MatrixAiPolicy.MAX_MESSAGE_CHARS + 50)
        assertEquals(MatrixAiPolicy.MAX_MESSAGE_CHARS, MatrixAiPolicy.promptText(message("\$x", long)).length)
        assertEquals("hello", MatrixAiPolicy.promptText(message("\$y", " hello ")))
        assertTrue(MatrixAiPolicy.promptText(message("\$z", "hello")).isNotEmpty())
    }

    private fun message(
        id: String,
        body: String,
        failed: Boolean = false,
        kind: MatrixMessageKind = MatrixMessageKind.TEXT,
    ) = MatrixMessage(
        eventId = id,
        roomId = "!room:matrix.org",
        senderId = "@alice:matrix.org",
        senderName = "Alice",
        body = body,
        timestamp = 1_700_000_000_000,
        isOwn = false,
        kind = kind,
        decryptionFailed = failed,
    )
}
