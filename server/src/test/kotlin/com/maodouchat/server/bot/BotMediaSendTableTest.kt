package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_MEDIA_SEND_TABLE
import com.maodouchat.server.plugins.BotMediaSendFields
import com.maodouchat.server.plugins.BotMediaSendGuard
import com.maodouchat.server.plugins.BotMediaSendKind
import com.maodouchat.server.plugins.BotMediaSendSpec
import com.maodouchat.server.plugins.buildBotMediaSendResponse
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BotMediaSendTableTest {

    private data class ExpectedMediaSend(
        val path: String,
        val command: String,
        val kind: BotMediaSendKind,
        val guardErrors: List<String>,
        val missingRequiredError: String,
        val messageType: String,
        val sizeLimit: Int?,
        val sizeTooLargeError: String?,
        val invalidBase64Error: String?,
        val responseKeys: List<String>,
    )

    private val expectedEntries = listOf(
        ExpectedMediaSend(
            path = "/api/bot/sendSticker",
            command = "sendSticker",
            kind = BotMediaSendKind.STICKER,
            guardErrors = listOf("stickers_disabled"),
            missingRequiredError = "chatId/emoji required",
            messageType = "STICKER",
            sizeLimit = null,
            sizeTooLargeError = null,
            invalidBase64Error = null,
            responseKeys = listOf("ok", "messageId", "emoji", "type"),
        ),
        ExpectedMediaSend(
            path = "/api/bot/sendPhoto",
            command = "sendPhoto",
            kind = BotMediaSendKind.PHOTO,
            guardErrors = listOf("media_upload_disabled", "image_send_disabled"),
            missingRequiredError = "chatId/photoBase64 required",
            messageType = "IMAGE",
            sizeLimit = 5 * 1024 * 1024,
            sizeTooLargeError = "photo too large (max 5MB)",
            invalidBase64Error = "invalid base64",
            responseKeys = listOf("ok", "messageId", "size", "type"),
        ),
        ExpectedMediaSend(
            path = "/api/bot/sendVideo",
            command = "sendVideo",
            kind = BotMediaSendKind.VIDEO,
            guardErrors = listOf("media_upload_disabled", "video_send_disabled"),
            missingRequiredError = "chatId/videoBase64 required",
            messageType = "VIDEO",
            sizeLimit = 12 * 1024 * 1024,
            sizeTooLargeError = "video too large (max 12MB)",
            invalidBase64Error = null,
            responseKeys = listOf("ok", "messageId", "size", "duration", "type"),
        ),
        ExpectedMediaSend(
            path = "/api/bot/sendAnimation",
            command = "sendAnimation",
            kind = BotMediaSendKind.ANIMATION,
            guardErrors = listOf("media_upload_disabled", "gif_send_disabled"),
            missingRequiredError = "chatId/animationBase64 required",
            messageType = "GIF",
            sizeLimit = 8 * 1024 * 1024,
            sizeTooLargeError = "animation too large (max 8MB)",
            invalidBase64Error = null,
            responseKeys = listOf("ok", "messageId", "size", "type"),
        ),
        ExpectedMediaSend(
            path = "/api/bot/sendVoice",
            command = "sendVoice",
            kind = BotMediaSendKind.VOICE,
            guardErrors = listOf("voice_messages_disabled", "media_upload_disabled"),
            missingRequiredError = "chatId/voice required",
            messageType = "VOICE",
            sizeLimit = 4 * 1024 * 1024,
            sizeTooLargeError = "voice too large (max 4MB)",
            invalidBase64Error = null,
            responseKeys = listOf("ok", "messageId", "duration", "size", "type"),
        ),
        ExpectedMediaSend(
            path = "/api/bot/sendAudio",
            command = "sendAudio",
            kind = BotMediaSendKind.AUDIO,
            guardErrors = listOf("media_upload_disabled"),
            missingRequiredError = "chatId/audioBase64 required",
            messageType = "FILE",
            sizeLimit = 10 * 1024 * 1024,
            sizeTooLargeError = "audio too large (max 10MB)",
            invalidBase64Error = null,
            responseKeys = listOf("ok", "messageId", "size", "duration", "type"),
        ),
        ExpectedMediaSend(
            path = "/api/bot/sendDocument",
            command = "sendDocument",
            kind = BotMediaSendKind.DOCUMENT,
            guardErrors = listOf("file_share_disabled", "media_upload_disabled"),
            missingRequiredError = "chatId/fileBase64 required",
            messageType = "FILE",
            sizeLimit = 8 * 1024 * 1024,
            sizeTooLargeError = "file too large (max 8MB)",
            invalidBase64Error = "invalid base64",
            responseKeys = listOf("ok", "messageId", "fileName", "size"),
        ),
    )

    @Test
    fun `table contains 7 unique media send routes with api bot prefix`() {
        assertEquals(7, expectedEntries.size)
        assertEquals(7, BOT_MEDIA_SEND_TABLE.size)

        val paths = BOT_MEDIA_SEND_TABLE.map(BotMediaSendSpec::path)
        assertEquals(paths.size, paths.toSet().size, "duplicate paths in BOT_MEDIA_SEND_TABLE")

        val commands = BOT_MEDIA_SEND_TABLE.map(BotMediaSendSpec::command)
        assertEquals(commands.size, commands.toSet().size, "duplicate commands in BOT_MEDIA_SEND_TABLE")

        val kinds = BOT_MEDIA_SEND_TABLE.map(BotMediaSendSpec::kind)
        assertEquals(kinds.size, kinds.toSet().size, "duplicate kinds in BOT_MEDIA_SEND_TABLE")
        assertEquals(BotMediaSendKind.entries.toSet(), kinds.toSet(), "enum kinds mismatch")

        BOT_MEDIA_SEND_TABLE.forEach { spec ->
            assertTrue(spec.path.startsWith("/api/bot/"), "expected /api/bot/ prefix for ${spec.path}")
            assertEquals("/api/bot/${spec.command}", spec.path, "path/command alignment mismatch for ${spec.path}")
        }
    }

    @Test
    fun `every spec matches exact contract for guards missingRequired messageType sizeLimit errors and responseKeys`() {
        assertEquals(expectedEntries.size, BOT_MEDIA_SEND_TABLE.size)
        expectedEntries.zip(BOT_MEDIA_SEND_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.path, actual.path, "path mismatch")
            assertEquals(expected.command, actual.command, "command mismatch for ${expected.path}")
            assertEquals(expected.kind, actual.kind, "kind mismatch for ${expected.path}")
            assertEquals(
                expected.guardErrors,
                actual.guards.map(BotMediaSendGuard::disabledError),
                "guard sequence mismatch for ${expected.path}",
            )
            assertEquals(
                expected.missingRequiredError,
                actual.missingRequiredError,
                "missingRequiredError mismatch for ${expected.path}",
            )
            assertEquals(expected.messageType, actual.messageType, "messageType mismatch for ${expected.path}")
            assertEquals(expected.sizeLimit, actual.sizeLimit, "sizeLimit mismatch for ${expected.path}")
            assertEquals(
                expected.sizeTooLargeError,
                actual.sizeTooLargeError,
                "sizeTooLargeError mismatch for ${expected.path}",
            )
            assertEquals(
                expected.invalidBase64Error,
                actual.invalidBase64Error,
                "invalidBase64Error mismatch for ${expected.path}",
            )
            assertEquals(expected.responseKeys, actual.responseKeys, "responseKeys mismatch for ${expected.path}")
        }
    }

    @Test
    fun `guard sequences missingRequired errors sizeTooLarge errors and key orders stay distinct across endpoints`() {
        val guardSequences = BOT_MEDIA_SEND_TABLE.map { it.guards.map(BotMediaSendGuard::disabledError) }
        assertEquals(guardSequences.size, guardSequences.toSet().size, "all 7 guard sequences must be distinct")

        val missingErrors = BOT_MEDIA_SEND_TABLE.map(BotMediaSendSpec::missingRequiredError)
        assertEquals(missingErrors.size, missingErrors.toSet().size, "all 7 missingRequiredError strings must be distinct")

        val sizeErrors = BOT_MEDIA_SEND_TABLE.mapNotNull(BotMediaSendSpec::sizeTooLargeError)
        assertEquals(6, sizeErrors.size)
        assertEquals(sizeErrors.size, sizeErrors.toSet().size, "all 6 sizeTooLargeError strings must be distinct")

        val byKind = BOT_MEDIA_SEND_TABLE.associateBy(BotMediaSendSpec::kind)
        // sendPhoto / sendVideo / sendAnimation keep media_upload_disabled FIRST
        listOf(BotMediaSendKind.PHOTO, BotMediaSendKind.VIDEO, BotMediaSendKind.ANIMATION).forEach { kind ->
            val errors = assertNotNull(byKind[kind]).guards.map(BotMediaSendGuard::disabledError)
            assertEquals(2, errors.size, "expected 2 guards for $kind")
            assertEquals("media_upload_disabled", errors[0], "media_upload_disabled must come first for $kind")
        }
        // sendVoice / sendDocument keep their specific guard BEFORE media_upload_disabled
        assertEquals(
            listOf("voice_messages_disabled", "media_upload_disabled"),
            assertNotNull(byKind[BotMediaSendKind.VOICE]).guards.map(BotMediaSendGuard::disabledError),
        )
        assertEquals(
            listOf("file_share_disabled", "media_upload_disabled"),
            assertNotNull(byKind[BotMediaSendKind.DOCUMENT]).guards.map(BotMediaSendGuard::disabledError),
        )
        // sendVoice puts duration before size; sendVideo and sendAudio put size before duration
        assertNotEquals(
            assertNotNull(byKind[BotMediaSendKind.VOICE]).responseKeys,
            assertNotNull(byKind[BotMediaSendKind.VIDEO]).responseKeys,
        )
        assertEquals(
            listOf("ok", "messageId", "duration", "size", "type"),
            assertNotNull(byKind[BotMediaSendKind.VOICE]).responseKeys,
        )
        assertEquals(
            listOf("ok", "messageId", "size", "duration", "type"),
            assertNotNull(byKind[BotMediaSendKind.AUDIO]).responseKeys,
        )
        // sendDocument omits "type"
        assertTrue("type" !in assertNotNull(byKind[BotMediaSendKind.DOCUMENT]).responseKeys)
    }

    @Test
    fun `parse rejects missing required fields and extracts expected fields for every spec`() {
        val byKind = BOT_MEDIA_SEND_TABLE.associateBy(BotMediaSendSpec::kind)
        val b64 = Base64.getEncoder().encodeToString("hello".toByteArray())

        // STICKER
        val sticker = assertNotNull(byKind[BotMediaSendKind.STICKER])
        assertNull(sticker.parse(buildJsonObject { put("chatId", "c1") }))
        assertNull(sticker.parse(buildJsonObject { put("emoji", "👍") }))
        val stickerFields = assertNotNull(
            sticker.parse(buildJsonObject { put("chatId", "c1"); put("emoji", "👍"); put("pack", "p1") }),
        )
        assertEquals("c1", stickerFields.chatId)
        assertEquals("👍", stickerFields.extra)
        assertEquals("p1", stickerFields.secondary)

        // PHOTO
        val photo = assertNotNull(byKind[BotMediaSendKind.PHOTO])
        assertNull(photo.parse(buildJsonObject { put("chatId", "c1") }))
        assertNull(photo.parse(buildJsonObject { put("photoBase64", b64) }))
        val photoFields = assertNotNull(
            photo.parse(buildJsonObject { put("chatId", "c1"); put("photoBase64", b64); put("caption", "cap") }),
        )
        assertEquals("c1", photoFields.chatId)
        assertEquals("cap", photoFields.caption)
        assertEquals(b64, photoFields.base64)

        // VIDEO
        val video = assertNotNull(byKind[BotMediaSendKind.VIDEO])
        assertNull(video.parse(buildJsonObject { put("chatId", "c1") }))
        assertNull(video.parse(buildJsonObject { put("videoBase64", b64) }))
        val videoFields = assertNotNull(
            video.parse(
                buildJsonObject {
                    put("chatId", "c1")
                    put("videoBase64", b64)
                    put("durationSec", 15)
                    put("caption", "vid")
                },
            ),
        )
        assertEquals("c1", videoFields.chatId)
        assertEquals("vid", videoFields.caption)
        assertEquals(15, videoFields.duration)
        assertEquals(b64, videoFields.base64)

        // ANIMATION
        val anim = assertNotNull(byKind[BotMediaSendKind.ANIMATION])
        assertNull(anim.parse(buildJsonObject { put("chatId", "c1") }))
        assertNull(anim.parse(buildJsonObject { put("animationBase64", b64) }))
        val animFields = assertNotNull(
            anim.parse(buildJsonObject { put("chatId", "c1"); put("gifBase64", b64); put("caption", "gif") }),
        )
        assertEquals("c1", animFields.chatId)
        assertEquals("gif", animFields.caption)
        assertEquals(b64, animFields.base64)

        // VOICE
        val voice = assertNotNull(byKind[BotMediaSendKind.VOICE])
        assertNull(voice.parse(buildJsonObject { put("chatId", "c1") }))
        assertNull(voice.parse(buildJsonObject { put("voice", b64) }))
        val voiceFields = assertNotNull(
            voice.parse(buildJsonObject { put("chatId", "c1"); put("voice", b64); put("duration", 7); put("caption", "vc") }),
        )
        assertEquals("c1", voiceFields.chatId)
        assertEquals("vc", voiceFields.caption)
        assertEquals(7, voiceFields.duration)
        assertEquals(b64, voiceFields.base64)

        // AUDIO
        val audio = assertNotNull(byKind[BotMediaSendKind.AUDIO])
        assertNull(audio.parse(buildJsonObject { put("chatId", "c1") }))
        assertNull(audio.parse(buildJsonObject { put("audioBase64", b64) }))
        val audioFields = assertNotNull(
            audio.parse(
                buildJsonObject {
                    put("chatId", "c1")
                    put("audioBase64", b64)
                    put("title", "track.mp3")
                    put("duration", 42)
                    put("caption", "au")
                },
            ),
        )
        assertEquals("c1", audioFields.chatId)
        assertEquals("track.mp3", audioFields.extra)
        assertEquals(42, audioFields.duration)
        assertEquals("au", audioFields.caption)
        assertEquals(b64, audioFields.base64)

        // DOCUMENT
        val doc = assertNotNull(byKind[BotMediaSendKind.DOCUMENT])
        assertNull(doc.parse(buildJsonObject { put("chatId", "c1") }))
        assertNull(doc.parse(buildJsonObject { put("fileBase64", b64) }))
        val docDefaultName = assertNotNull(
            doc.parse(buildJsonObject { put("chatId", "c1"); put("fileBase64", b64) }),
        )
        assertEquals("document.bin", docDefaultName.extra)
        val docFields = assertNotNull(
            doc.parse(
                buildJsonObject {
                    put("chatId", "c1")
                    put("fileBase64", b64)
                    put("fileName", "report.pdf")
                    put("caption", "doc")
                },
            ),
        )
        assertEquals("c1", docFields.chatId)
        assertEquals("report.pdf", docFields.extra)
        assertEquals("doc", docFields.caption)
        assertEquals(b64, docFields.base64)
    }

    @Test
    fun `measureSize preserves strict invalid-base64 vs zero-fallback semantics`() {
        val byKind = BOT_MEDIA_SEND_TABLE.associateBy(BotMediaSendSpec::kind)
        val bad = BotMediaSendFields(chatId = "c1", base64 = "!!!not-base64!!!")
        val goodB64 = Base64.getEncoder().encodeToString("hello".toByteArray())
        val good = BotMediaSendFields(chatId = "c1", base64 = goodB64)

        assertNull(assertNotNull(byKind[BotMediaSendKind.STICKER]).measureSize(bad))
        assertNull(assertNotNull(byKind[BotMediaSendKind.PHOTO]).measureSize(bad))
        assertNull(assertNotNull(byKind[BotMediaSendKind.DOCUMENT]).measureSize(bad))
        assertEquals(0, assertNotNull(byKind[BotMediaSendKind.VIDEO]).measureSize(bad))
        assertEquals(0, assertNotNull(byKind[BotMediaSendKind.ANIMATION]).measureSize(bad))
        assertEquals(0, assertNotNull(byKind[BotMediaSendKind.VOICE]).measureSize(bad))
        assertEquals(0, assertNotNull(byKind[BotMediaSendKind.AUDIO]).measureSize(bad))

        assertEquals(5, assertNotNull(byKind[BotMediaSendKind.PHOTO]).measureSize(good))
        assertEquals(5, assertNotNull(byKind[BotMediaSendKind.DOCUMENT]).measureSize(good))
        assertEquals(5, assertNotNull(byKind[BotMediaSendKind.VIDEO]).measureSize(good))
        assertEquals(5, assertNotNull(byKind[BotMediaSendKind.ANIMATION]).measureSize(good))
        assertEquals(5, assertNotNull(byKind[BotMediaSendKind.VOICE]).measureSize(good))
        assertEquals(5, assertNotNull(byKind[BotMediaSendKind.AUDIO]).measureSize(good))
    }

    @Test
    fun `buildBotMediaSendResponse preserves exact key order and field types`() {
        val byKind = BOT_MEDIA_SEND_TABLE.associateBy(BotMediaSendSpec::kind)

        val stickerResp = buildBotMediaSendResponse(
            spec = assertNotNull(byKind[BotMediaSendKind.STICKER]),
            messageId = "bot_1",
            fields = BotMediaSendFields(chatId = "c1", extra = "👍", secondary = "p1"),
            size = null,
        )
        assertEquals(listOf("ok", "messageId", "emoji", "type"), stickerResp.keys.toList())
        assertEquals(true, (stickerResp["ok"] as JsonPrimitive).booleanOrNull)
        assertEquals("bot_1", (stickerResp["messageId"] as JsonPrimitive).contentOrNull)
        assertEquals("👍", (stickerResp["emoji"] as JsonPrimitive).contentOrNull)
        assertEquals("STICKER", (stickerResp["type"] as JsonPrimitive).contentOrNull)

        val voiceResp = buildBotMediaSendResponse(
            spec = assertNotNull(byKind[BotMediaSendKind.VOICE]),
            messageId = "bot_2",
            fields = BotMediaSendFields(chatId = "c1", duration = 9),
            size = 123,
        )
        assertEquals(listOf("ok", "messageId", "duration", "size", "type"), voiceResp.keys.toList())
        assertEquals(9, (voiceResp["duration"] as JsonPrimitive).intOrNull)
        assertEquals(123, (voiceResp["size"] as JsonPrimitive).intOrNull)
        assertEquals("VOICE", (voiceResp["type"] as JsonPrimitive).contentOrNull)

        val docResp = buildBotMediaSendResponse(
            spec = assertNotNull(byKind[BotMediaSendKind.DOCUMENT]),
            messageId = "bot_3",
            fields = BotMediaSendFields(chatId = "c1", extra = "a.pdf"),
            size = 456,
        )
        assertEquals(listOf("ok", "messageId", "fileName", "size"), docResp.keys.toList())
        assertEquals("a.pdf", (docResp["fileName"] as JsonPrimitive).contentOrNull)
        assertEquals(456, (docResp["size"] as JsonPrimitive).intOrNull)
    }

    @Test
    fun `buildContent delegates faithfully to original builders`() {
        val byKind = BOT_MEDIA_SEND_TABLE.associateBy(BotMediaSendSpec::kind)

        assertEquals(
            "👍\n[stickerPack:p1]",
            assertNotNull(byKind[BotMediaSendKind.STICKER]).buildContent(
                BotMediaSendFields(chatId = "c1", extra = "👍", secondary = "p1"),
                null,
            ),
        )
        assertEquals(
            "🖼 photo 5B\ncap\n[botPhotoSize:5]",
            assertNotNull(byKind[BotMediaSendKind.PHOTO]).buildContent(
                BotMediaSendFields(chatId = "c1", caption = "cap"),
                5,
            ),
        )
        assertEquals(
            "🎬 video 12s (5B)\nv\n[botVideoSize:5]",
            assertNotNull(byKind[BotMediaSendKind.VIDEO]).buildContent(
                BotMediaSendFields(chatId = "c1", caption = "v", duration = 12),
                5,
            ),
        )
        assertEquals(
            "✨ gif/animation (5B)\ng\n[botAnimSize:5]",
            assertNotNull(byKind[BotMediaSendKind.ANIMATION]).buildContent(
                BotMediaSendFields(chatId = "c1", caption = "g"),
                5,
            ),
        )
        assertEquals(
            "🎤 voice 7s (5B)\nvc\n[botVoiceSize:5]",
            assertNotNull(byKind[BotMediaSendKind.VOICE]).buildContent(
                BotMediaSendFields(chatId = "c1", caption = "vc", duration = 7),
                5,
            ),
        )
        assertEquals(
            "🎵 audio t 42s (5B)\nau\n[botAudioSize:5]",
            assertNotNull(byKind[BotMediaSendKind.AUDIO]).buildContent(
                BotMediaSendFields(chatId = "c1", caption = "au", extra = "t", duration = 42),
                5,
            ),
        )
        assertEquals(
            "📎 a.pdf (5 bytes)\nd\n[botFileName:a.pdf]\n[botFileSize:5]",
            assertNotNull(byKind[BotMediaSendKind.DOCUMENT]).buildContent(
                BotMediaSendFields(chatId = "c1", caption = "d", extra = "a.pdf"),
                5,
            ),
        )
    }
}
