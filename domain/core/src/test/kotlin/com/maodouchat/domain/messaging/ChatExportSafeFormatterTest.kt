package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import java.io.IOException
import java.io.StringWriter
import java.io.Writer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.json.JSONObject

class ChatExportSafeFormatterTest {

    private val nowMs = 1_700_000_000_000L

    private fun msg(
        id: String,
        chatId: String = "chat-1",
        senderId: String = "alice",
        content: String = "hello",
        type: MessageType = MessageType.TEXT,
        timestamp: Long = nowMs - 1_000L,
        meta: MessageMeta = MessageMeta(),
        expiresAt: Long? = null,
    ) = Message(
        id = id,
        chatId = chatId,
        senderId = senderId,
        content = content,
        type = type,
        timestamp = timestamp,
        status = MessageStatus.READ,
        meta = meta,
        expiresAt = expiresAt,
    )

    @Test
    fun prepareMessages_filtersCrossChatSystemSkDistExpiredAndMarksPartial() {
        val newestFirst = listOf(
            msg("m4", content = "newest", timestamp = nowMs - 100L),
            msg("m-other", chatId = "chat-2", content = "wrong chat", timestamp = nowMs - 150L),
            msg("m-sys", type = MessageType.SYSTEM, content = "sys", timestamp = nowMs - 200L),
            msg("m-sk", type = MessageType.SK_DIST, content = "secret-key-blob", timestamp = nowMs - 250L),
            msg("m-exp", content = "expired", expiresAt = nowMs - 1L, timestamp = nowMs - 300L),
            msg("m3", content = "middle", expiresAt = nowMs + 60_000L, timestamp = nowMs - 400L),
            msg("m2", content = "older-kept", timestamp = nowMs - 500L),
            msg("m1", content = "oldest-beyond-cap", timestamp = nowMs - 600L),
        )
        val prepared = ChatExportSafeFormatter.prepareMessages(
            chatId = "chat-1",
            newestFirstMessages = newestFirst,
            maxMessages = 6,
            nowMs = nowMs,
        )

        assertTrue(prepared.partial)
        assertEquals(listOf("m2", "m3", "m4"), prepared.messages.map { it.id })
        assertEquals(4, prepared.skippedCount)
    }

    @Test
    fun renderSafeContent_stripsMetaRedactsRevokedViewOnceAndMediaUris() {
        val withEmbeddedMeta = msg(
            "m-meta",
            content = "hello<meta>{\"attachmentKeyBase64\":\"TOPSECRETKEY\",\"attachmentIvBase64\":\"IV123\"}</meta>",
        )
        assertEquals("hello", ChatExportSafeFormatter.renderSafeContent(withEmbeddedMeta))

        val revoked = msg("m-revoked", type = MessageType.REVOKED, content = "leaked revoked text")
        assertEquals("[消息已撤回]", ChatExportSafeFormatter.renderSafeContent(revoked))

        val viewOnce = msg(
            "m-once",
            type = MessageType.IMAGE,
            content = "file:///cache/secret.jpg",
            meta = MessageMeta(viewOnce = true, fileName = "secret.jpg"),
        )
        assertEquals("[阅后即焚]", ChatExportSafeFormatter.renderSafeContent(viewOnce))

        val gif = msg("m-gif", type = MessageType.GIF, content = "content://cache/private.gif")
        assertEquals("[动图]", ChatExportSafeFormatter.renderSafeContent(gif))

        val file = msg(
            "m-file",
            type = MessageType.FILE,
            content = "raw",
            meta = MessageMeta(fileName = "/data/user/0/app/report\nfinal.pdf"),
        )
        assertEquals("[文件] reportfinal.pdf", ChatExportSafeFormatter.renderSafeContent(file))
    }

    @Test
    fun writeStream_jsonOmitsCryptoKeysAndIncludesSafeMetadata() {
        val messages = listOf(
            msg(
                "m1",
                senderId = "me-1",
                content = "quote \"hi\" \\ line\nemoji 🌍<meta>{\"attachmentKeyBase64\":\"KEYSECRET\"}</meta>",
                meta = MessageMeta(
                    replyToId = "m0",
                    forwardedFrom = "Team",
                    attachmentId = "att-1",
                    attachmentKeyBase64 = "KEYSECRET",
                    attachmentIvBase64 = "IVSECRET",
                    attachmentCipherSha256 = "CIPHERSHA",
                    attachmentPlainSha256 = "PLAINSHA",
                ),
            ),
            msg(
                "m2",
                senderId = "alice",
                type = MessageType.FILE,
                content = "file:///private/path.pdf",
                meta = MessageMeta(
                    fileName = "../../docs/budget.pdf",
                    fileMimeType = "application/pdf",
                    fileSizeBytes = 2048L,
                    attachmentId = "att-2",
                    attachmentKeyBase64 = "FILEKEYSECRET",
                    attachmentIvBase64 = "FILEIVSECRET",
                ),
            ),
            msg(
                "m3",
                senderId = "alice",
                type = MessageType.IMAGE,
                content = "file:///private/viewonce.jpg",
                meta = MessageMeta(
                    viewOnce = true,
                    fileName = "hidden.jpg",
                    fileMimeType = "image/jpeg",
                    fileSizeBytes = 999L,
                    replyToId = "should-hide",
                ),
            ),
            msg(
                "m4",
                senderId = "alice",
                type = MessageType.REVOKED,
                content = "deleted-plaintext",
                meta = MessageMeta(replyToId = "revoked-reply", forwardedFrom = "secret-source"),
            ),
        )
        val metadata = ChatExportMetadata(
            chatId = "chat-1",
            chatName = "Project Room",
            isGroup = true,
            ownerUserId = "me-1",
            scope = ChatExportScope.RECENT_200,
            exportedAtMs = nowMs,
            exportedAtText = "2023-11-15 06:13:20",
            skippedCount = 2,
            partial = true,
        )
        val writer = StringWriter()
        val result = ChatExportSafeFormatter.writeStream(
            writer = writer,
            format = ChatExportFormat.JSON,
            metadata = metadata,
            messages = messages,
            ownerId = "me-1",
            resolveSenderName = { id -> if (id == "alice") "Alice" else "Me" },
        )

        assertEquals(ChatExportWriteResult.Success(exportedCount = 4, skippedCount = 2), result)
        val raw = writer.toString()
        listOf(
            "KEYSECRET",
            "IVSECRET",
            "FILEKEYSECRET",
            "FILEIVSECRET",
            "CIPHERSHA",
            "PLAINSHA",
            "att-1",
            "att-2",
            "file:///private",
            "deleted-plaintext",
            "hidden.jpg",
            "should-hide",
            "revoked-reply",
            "secret-source",
            "<meta>",
        ).forEach { forbidden ->
            assertFalse(raw.contains(forbidden), "JSON export must not leak $forbidden")
        }
        val parsed = JSONObject(raw)
        assertEquals(2, parsed.getInt("formatVersion"))
        assertEquals("local_decrypted", parsed.getString("source"))
        assertEquals("recent_200", parsed.getString("scope"))
        assertEquals(4, parsed.getInt("messageCount"))
        assertEquals(2, parsed.getInt("skippedCount"))
        assertTrue(parsed.getBoolean("partial"))
        assertFalse(parsed.getBoolean("mediaIncluded"))

        val items = parsed.getJSONArray("messages")
        val first = items.getJSONObject(0)
        assertTrue(first.getBoolean("isSelf"))
        assertEquals("quote \"hi\" \\ line\nemoji 🌍", first.getString("content"))
        assertEquals("m0", first.getString("replyToId"))
        assertEquals("Team", first.getString("forwardedFrom"))

        val fileItem = items.getJSONObject(1)
        val fileMedia = fileItem.getJSONObject("media")
        assertFalse(fileMedia.getBoolean("included"))
        assertEquals("budget.pdf", fileMedia.getString("fileName"))
        assertEquals("application/pdf", fileMedia.getString("mimeType"))
        assertEquals(2048L, fileMedia.getLong("sizeBytes"))

        val viewOnceItem = items.getJSONObject(2)
        assertEquals("[阅后即焚]", viewOnceItem.getString("content"))
        assertTrue(viewOnceItem.getJSONObject("media").getBoolean("viewOnce"))
        assertFalse(viewOnceItem.getJSONObject("media").has("fileName"))
        assertFalse(viewOnceItem.has("replyToId"))

        val revokedItem = items.getJSONObject(3)
        assertEquals("[消息已撤回]", revokedItem.getString("content"))
        assertFalse(revokedItem.has("replyToId"))
        assertFalse(revokedItem.has("forwardedFrom"))
    }

    @Test
    fun writeStream_textSanitizesHeaderAndReportsBoundaries() {
        val metadata = ChatExportMetadata(
            chatId = "chat-1",
            chatName = "Team\nInjected=true",
            isGroup = true,
            ownerUserId = "me-1",
            scope = ChatExportScope.RECENT_2000,
            exportedAtMs = nowMs,
            exportedAtText = "2023-11-15 06:13:20",
            skippedCount = 1,
            partial = false,
        )
        val writer = StringWriter()
        val result = ChatExportSafeFormatter.writeStream(
            writer = writer,
            format = ChatExportFormat.TEXT,
            metadata = metadata,
            messages = listOf(
                msg("m1", senderId = "me-1", content = "hello"),
                msg("m2", senderId = "alice", type = MessageType.VOICE, content = "file:///voice.m4a"),
            ),
            ownerId = "me-1",
            resolveSenderName = { id -> if (id == "alice") "Alice\nFake" else id },
        )

        assertEquals(ChatExportWriteResult.Success(exportedCount = 2, skippedCount = 1), result)
        val output = writer.toString()
        assertTrue(output.startsWith("=== Team Injected=true ===\n"))
        assertTrue(output.contains("format_version=2\n"))
        assertTrue(output.contains("scope=recent_2000\n"))
        assertTrue(output.contains("count=2\n"))
        assertTrue(output.contains("skipped=1\n"))
        assertTrue(output.contains("partial=false\n"))
        assertTrue(output.contains("media_included=false\n"))
        assertTrue(output.contains("] 我: hello\n"))
        assertTrue(output.contains("] Alice Fake: [语音]\n"))
        assertFalse(output.contains("file:///voice.m4a"))
    }

    @Test
    fun writeStream_handlesCancelSessionInvalidEmptyAndIoFailure() {
        val metadata = ChatExportMetadata(
            chatId = "chat-1",
            chatName = "Chat",
            isGroup = false,
            ownerUserId = "me-1",
            scope = ChatExportScope.RECENT_200,
            exportedAtMs = nowMs,
            skippedCount = 0,
            partial = false,
        )
        val messages = (1..20).map { index -> msg("m$index", content = "line-$index") }

        assertEquals(
            ChatExportWriteResult.Empty,
            ChatExportSafeFormatter.writeStream(StringWriter(), ChatExportFormat.JSON, metadata, emptyList(), "me-1", { it }),
        )

        var progressCalls = 0
        assertEquals(
            ChatExportWriteResult.Cancelled,
            ChatExportSafeFormatter.writeStream(
                writer = StringWriter(),
                format = ChatExportFormat.JSON,
                metadata = metadata,
                messages = messages,
                ownerId = "me-1",
                resolveSenderName = { it },
                isCancelled = { progressCalls >= 3 },
                onProgress = { _, _ -> progressCalls += 1 },
            ),
        )

        var sessionChecks = 0
        assertEquals(
            ChatExportWriteResult.SessionInvalid,
            ChatExportSafeFormatter.writeStream(
                writer = StringWriter(),
                format = ChatExportFormat.TEXT,
                metadata = metadata,
                messages = messages,
                ownerId = "me-1",
                resolveSenderName = { it },
                isSessionValid = {
                    sessionChecks += 1
                    sessionChecks == 1
                },
            ),
        )

        val failingWriter = object : Writer() {
            override fun write(cbuf: CharArray, off: Int, len: Int) {
                throw IOException("disk full")
            }

            override fun flush() = Unit
            override fun close() = Unit
        }
        assertEquals(
            ChatExportWriteResult.Failed,
            ChatExportSafeFormatter.writeStream(failingWriter, ChatExportFormat.JSON, metadata, messages, "me-1", { it }),
        )
    }
}
