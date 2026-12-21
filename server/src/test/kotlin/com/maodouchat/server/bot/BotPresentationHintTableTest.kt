package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_PRESENTATION_HINT_TABLE
import com.maodouchat.server.plugins.BotHintGuard
import com.maodouchat.server.plugins.BotHintParseMode
import com.maodouchat.server.plugins.BotPresentationHintSpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BotPresentationHintTableTest {

    private data class ExpectedPresentationHint(
        val path: String,
        val command: String,
        val disabledErrorsInOrder: List<String>,
        val defaultHint: String?,
        val contentPrefix: String,
        val parseMode: BotHintParseMode,
    )

    private val expectedEntries = listOf(
        // BotPresentationHintVisualGifRoutes.kt
        ExpectedPresentationHint(
            path = "/api/bot/sendGifHint",
            command = "sendGifHint",
            disabledErrorsInOrder = listOf("gif_send_disabled"),
            defaultHint = "GIF send can be toggled separately from images",
            contentPrefix = "🎞️ ",
            parseMode = BotHintParseMode.SEND_HINT_FIELDS,
        ),
        // BotPresentationHintVisualPhotoRoutes.kt
        ExpectedPresentationHint(
            path = "/api/bot/sendPhotoHint",
            command = "sendPhotoHint",
            disabledErrorsInOrder = listOf("image_send_disabled"),
            defaultHint = "Photo send is available",
            contentPrefix = "🖼️ ",
            parseMode = BotHintParseMode.SEND_HINT_FIELDS,
        ),
        // BotPresentationHintVisualVideoRoutes.kt
        ExpectedPresentationHint(
            path = "/api/bot/sendVideoHint",
            command = "sendVideoHint",
            disabledErrorsInOrder = listOf("video_send_disabled"),
            defaultHint = "Video send is available",
            contentPrefix = "🎬 ",
            parseMode = BotHintParseMode.SEND_HINT_FIELDS,
        ),
        // BotPresentationHintInfoFileRoutes.kt
        ExpectedPresentationHint(
            path = "/api/bot/sendDownloadHint",
            command = "sendDownloadHint",
            disabledErrorsInOrder = listOf("auto_download_disabled"),
            defaultHint = "Auto-download is on for this network",
            contentPrefix = "⬇️ ",
            parseMode = BotHintParseMode.SEND_HINT_FIELDS,
        ),
        ExpectedPresentationHint(
            path = "/api/bot/sendFileHint",
            command = "sendFileHint",
            disabledErrorsInOrder = listOf("file_share_disabled"),
            defaultHint = "File share is available",
            contentPrefix = "📎 ",
            parseMode = BotHintParseMode.SEND_HINT_FIELDS,
        ),
        // BotPresentationHintInfoQrRoutes.kt
        ExpectedPresentationHint(
            path = "/api/bot/sendQrHint",
            command = "sendQrHint",
            disabledErrorsInOrder = listOf("qr_code_disabled"),
            defaultHint = "Scan my QR to connect",
            contentPrefix = "📷 ",
            parseMode = BotHintParseMode.SEND_HINT_FIELDS,
        ),
        // BotPresentationHintSafetyContentRoutes.kt
        ExpectedPresentationHint(
            path = "/api/bot/sendSafetyHint",
            command = "sendSafetyHint",
            disabledErrorsInOrder = listOf("safety_code_disabled"),
            defaultHint = "Verify safety code out-of-band",
            contentPrefix = "🔐 ",
            parseMode = BotHintParseMode.SEND_HINT_FIELDS,
        ),
        ExpectedPresentationHint(
            path = "/api/bot/sendSpoilerHint",
            command = "sendSpoilerHint",
            disabledErrorsInOrder = listOf("spoiler_media_disabled"),
            defaultHint = "Spoiler media: tap to reveal",
            contentPrefix = "🌫️ ",
            parseMode = BotHintParseMode.SEND_HINT_FIELDS,
        ),
        // BotPresentationHintSafetyInviteRoutes.kt
        ExpectedPresentationHint(
            path = "/api/bot/sendInviteHint",
            command = "sendInviteHint",
            disabledErrorsInOrder = listOf("group_invites_disabled"),
            defaultHint = "Invite link ready",
            contentPrefix = "INVITEHINT:",
            parseMode = BotHintParseMode.SEND_HINT_FIELDS,
        ),
        // BotPresentationHintSafetySecretRoutes.kt（sendSecretHint 为 410 墓碑，不入表）
        ExpectedPresentationHint(
            path = "/api/bot/sendSecureHint",
            command = "sendSecureHint",
            disabledErrorsInOrder = listOf("screen_secure_disabled"),
            defaultHint = "Screen capture protection is active",
            contentPrefix = "🛡️ ",
            parseMode = BotHintParseMode.SEND_HINT_FIELDS,
        ),
        // BotPresentationHintVisualWatermarkRoutes.kt
        ExpectedPresentationHint(
            path = "/api/bot/sendWatermarkHint",
            command = "sendWatermarkHint",
            disabledErrorsInOrder = listOf("blind_watermark_disabled"),
            defaultHint = "Blind watermarks embed user id + time for leak forensics",
            contentPrefix = "🔏 ",
            parseMode = BotHintParseMode.SEND_HINT_FIELDS,
        ),
        // BotPresentationHintGeoRoutes.kt
        ExpectedPresentationHint(
            path = "/api/bot/sendLocationHint",
            command = "sendLocationHint",
            disabledErrorsInOrder = listOf("static_location_disabled"),
            defaultHint = "Share a static pin",
            contentPrefix = "📍 ",
            parseMode = BotHintParseMode.SEND_HINT_FIELDS,
        ),
    )

    @Test
    fun `table size equals 12 isomorphic routes with unique paths and excludes sendSecretHint tombstone`() {
        assertEquals(12, expectedEntries.size)
        assertEquals(12, BOT_PRESENTATION_HINT_TABLE.size)

        val paths = BOT_PRESENTATION_HINT_TABLE.map(BotPresentationHintSpec::path)
        assertEquals(paths.size, paths.toSet().size, "BOT_PRESENTATION_HINT_TABLE contains duplicate paths")
        assertFalse("/api/bot/sendSecretHint" in paths, "410 tombstone sendSecretHint must stay in BotPresentationHintSafetySecretRoutes.kt")
    }

    @Test
    fun `every spec matches external contract fields and guard order verbatim`() {
        assertEquals(expectedEntries.size, BOT_PRESENTATION_HINT_TABLE.size)
        expectedEntries.zip(BOT_PRESENTATION_HINT_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.path, actual.path, "path mismatch")
            assertEquals(expected.command, actual.command, "command mismatch for ${expected.path}")
            assertEquals(
                expected.disabledErrorsInOrder.size,
                actual.guards.size,
                "guard count mismatch for ${expected.path}",
            )
            assertEquals(
                expected.disabledErrorsInOrder,
                actual.guards.map(BotHintGuard::disabledError),
                "guard order/disabledError mismatch for ${expected.path}",
            )
            actual.guards.forEach { guard ->
                assertNotNull(guard.predicate as (() -> Boolean)?, "guard predicate must not be null for ${expected.path}")
            }
            assertEquals(expected.defaultHint, actual.defaultHint, "defaultHint mismatch for ${expected.path}")
            assertEquals(expected.contentPrefix, actual.contentPrefix, "contentPrefix mismatch for ${expected.path}")
            assertEquals(expected.parseMode, actual.parseMode, "parseMode mismatch for ${expected.path}")
        }
    }

    @Test
    fun `paths preserve original file group order and use api bot prefix`() {
        assertEquals(
            expectedEntries.map(ExpectedPresentationHint::path),
            BOT_PRESENTATION_HINT_TABLE.map(BotPresentationHintSpec::path),
        )
        BOT_PRESENTATION_HINT_TABLE.forEach { spec ->
            assertTrue(spec.path.startsWith("/api/bot/"), "expected /api/bot/ prefix for ${spec.path}")
            assertEquals("/api/bot/${spec.command}", spec.path, "path/command alignment mismatch for ${spec.path}")
        }
    }
}
