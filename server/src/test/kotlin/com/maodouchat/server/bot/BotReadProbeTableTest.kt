package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_HEALTH_READ_PROBE_ROUTES
import com.maodouchat.server.plugins.BOT_MEDIA_PROFILE_READ_PROBE_ROUTES
import com.maodouchat.server.plugins.BOT_READ_PROBE_TABLE
import com.maodouchat.server.plugins.BOT_STATUS_META_READ_PROBE_ROUTES
import com.maodouchat.server.plugins.BOT_TRUST_FLAGS_READ_PROBE_ROUTES
import com.maodouchat.server.plugins.BOT_WIDGET_PING_READ_PROBE_ROUTES
import com.maodouchat.server.plugins.BotReadProbeField
import com.maodouchat.server.plugins.BotReadProbeSpec
import com.maodouchat.server.plugins.buildBotReadProbePayload
import com.maodouchat.server.repository.BotDto
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BotReadProbeTableTest {

    private data class ExpectedReadProbe(
        val path: String,
        val command: String,
        val keyOrder: List<String>,
    )

    private val expectedTrustFlagKeys = listOf(
        "ok",
        "nudgeEnabled",
        "safetyCodeEnabled",
        "qrCodeEnabled",
        "contactCardEnabled",
        "spoilerMediaEnabled",
        "autoDownloadEnabled",
        "staticLocationEnabled",
        "fileShareEnabled",
        "secretChatEnabled",
        "screenSecureRuntimeEnabled",
        "imageSendEnabled",
        "videoSendEnabled",
        "gifSendEnabled",
        "blindWatermarkEnabled",
        "voiceCallEnabled",
        "videoCallEnabled",
        "chatWallpaperEnabled",
        "chatFontScaleEnabled",
        "unreadPriorityEnabled",
        "ringtoneEnabled",
        "notificationSoundEnabled",
        "notificationPreviewEnabled",
        "pushNotificationsEnabled",
        "taskRemindersEnabled",
        "dndEnabled",
        "inAppSoundsEnabled",
        "hapticsEnabled",
        "chatAnimationsEnabled",
        "navTransitionsEnabled",
        "screenshotDetectEnabled",
        "recentsExclusionEnabled",
        "secretCopyBlockEnabled",
        "secretMediaExportBlockEnabled",
        "secretForwardBlockEnabled",
        "secretChatExportBlockEnabled",
        "secretAutoDisappearEnabled",
        "secretLinkPreviewBlockEnabled",
        "secretExternalLinkBlockEnabled",
        "secretNotifPreviewBlockEnabled",
        "secretListPreviewBlockEnabled",
        "secretReactionBlockEnabled",
        "secretStarBlockEnabled",
        "captureAlertEnabled",
        "sealedSenderEnabled",
        "forceE2eeBanner",
        "serverTime",
    )

    private val expectedEntries = listOf(
        // BotPresentationProbesHealthRoutes.kt
        ExpectedReadProbe("/api/bot/getVersion", "getVersion", listOf("ok", "botId", "api", "surface", "serverTime")),
        ExpectedReadProbe("/api/bot/healthz", "healthz", listOf("ok", "botId", "status", "serverTime")),
        ExpectedReadProbe("/api/bot/uptime", "uptime", listOf("ok", "botId", "serverTime", "surface")),
        ExpectedReadProbe("/api/bot/echoTime", "echoTime", listOf("ok", "botId", "serverTime", "surface")),
        ExpectedReadProbe("/api/bot/versionz", "versionz", listOf("ok", "botId", "surface", "serverTime")),
        ExpectedReadProbe("/api/bot/statusz", "statusz", listOf("ok", "status", "botId", "surface", "serverTime")),
        // BotPresentationProbesFlagsRoutes.kt
        ExpectedReadProbe("/api/bot/getTrustFlags", "getTrustFlags", expectedTrustFlagKeys),
        // BotPresentationStatusQueryMetaRoutes.kt
        ExpectedReadProbe("/api/bot/getServerTime", "getServerTime", listOf("ok", "serverTime")),
        ExpectedReadProbe("/api/bot/whoami", "whoami", listOf("ok", "botId", "name", "username", "enabled")),
        // BotPresentationWidgetsProbeRoutes.kt (getMyStats retained in original file)
        ExpectedReadProbe("/api/bot/ping", "ping", listOf("ok", "botId", "ts")),
        // BotMediaProfileReadRoutes.kt (uses botSendRateLimiter, omits ok)
        ExpectedReadProbe("/api/bot/getMyDescription", "getMyDescription", listOf("botId", "description", "name", "username")),
        ExpectedReadProbe("/api/bot/getMyName", "getMyName", listOf("botId", "name", "username")),
    )

    private val sampleBot = BotDto(
        id = "bot_test_1",
        ownerUserId = "user_1",
        name = "Test Bot",
        username = "test_bot",
        description = "Test desc",
        tokenPrefix = "mdc_bot",
        enabled = true,
        createdAt = 1L,
        updatedAt = 2L,
    )

    @Test
    fun `table size equals 12 unique paths and excludes non-isomorphic read routes`() {
        assertEquals(6, BOT_HEALTH_READ_PROBE_ROUTES.size)
        assertEquals(1, BOT_TRUST_FLAGS_READ_PROBE_ROUTES.size)
        assertEquals(2, BOT_STATUS_META_READ_PROBE_ROUTES.size)
        assertEquals(1, BOT_WIDGET_PING_READ_PROBE_ROUTES.size)
        assertEquals(2, BOT_MEDIA_PROFILE_READ_PROBE_ROUTES.size)
        assertEquals(12, expectedEntries.size)
        assertEquals(12, BOT_READ_PROBE_TABLE.size)

        val paths = BOT_READ_PROBE_TABLE.map(BotReadProbeSpec::path)
        assertEquals(paths.size, paths.toSet().size, "BOT_READ_PROBE_TABLE contains duplicate paths")
        listOf(
            "/api/bot/getMyStats",
            "/api/bot/listChatPolls",
            "/api/bot/getChatHistory",
            "/api/bot/health",
            "/api/bot/getMe",
        ).forEach { excluded ->
            assertFalse(excluded in paths, "$excluded must stay in its original route file")
        }
    }

    @Test
    fun `every spec matches expected path command and exact response key order`() {
        expectedEntries.zip(BOT_READ_PROBE_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.path, actual.path, "path mismatch")
            assertEquals(expected.command, actual.command, "command mismatch for ${expected.path}")
            assertTrue(actual.path.startsWith("/api/bot/"), "expected /api/bot/ prefix for ${actual.path}")
            assertEquals(
                expected.keyOrder,
                actual.fields.map(BotReadProbeField::name),
                "response key order mismatch for ${expected.path}",
            )
            val fieldNames = actual.fields.map(BotReadProbeField::name)
            assertEquals(fieldNames.size, fieldNames.toSet().size, "duplicate field names in ${expected.path}")
        }
    }

    @Test
    fun `getTrustFlags preserves exact 47 keys and field sequence`() {
        val spec = BOT_READ_PROBE_TABLE.first { it.path == "/api/bot/getTrustFlags" }
        assertEquals(47, expectedTrustFlagKeys.size)
        assertEquals(47, spec.fields.size)
        assertEquals(expectedTrustFlagKeys, spec.fields.map(BotReadProbeField::name))
    }

    @Test
    fun `rendered JSON payloads preserve key order and exact static and bot values`() {
        val fixedNow = 1700000000123L
        val byPath = BOT_READ_PROBE_TABLE.associateBy(BotReadProbeSpec::path)

        val nonFlagEntries = expectedEntries.filterNot { it.path == "/api/bot/getTrustFlags" }
        nonFlagEntries.forEach { expected ->
            val payload = buildBotReadProbePayload(byPath.getValue(expected.path), sampleBot, fixedNow)
            assertEquals(expected.keyOrder, payload.keys.toList(), "JSON key order drift for ${expected.path}")
        }

        val version = buildBotReadProbePayload(byPath.getValue("/api/bot/getVersion"), sampleBot, fixedNow)
        assertEquals(true, (version["ok"] as JsonPrimitive).booleanOrNull)
        assertEquals(sampleBot.id, (version["botId"] as JsonPrimitive).content)
        assertEquals("maodouchat-bot", (version["api"] as JsonPrimitive).content)
        assertEquals(34, (version["surface"] as JsonPrimitive).intOrNull)
        assertEquals(fixedNow, (version["serverTime"] as JsonPrimitive).longOrNull)

        val healthz = buildBotReadProbePayload(byPath.getValue("/api/bot/healthz"), sampleBot, fixedNow)
        assertEquals("up", (healthz["status"] as JsonPrimitive).content)

        val uptime = buildBotReadProbePayload(byPath.getValue("/api/bot/uptime"), sampleBot, fixedNow)
        assertEquals(39, (uptime["surface"] as JsonPrimitive).intOrNull)

        val echoTime = buildBotReadProbePayload(byPath.getValue("/api/bot/echoTime"), sampleBot, fixedNow)
        assertEquals(39, (echoTime["surface"] as JsonPrimitive).intOrNull)

        val versionz = buildBotReadProbePayload(byPath.getValue("/api/bot/versionz"), sampleBot, fixedNow)
        assertEquals(60, (versionz["surface"] as JsonPrimitive).intOrNull)

        val statusz = buildBotReadProbePayload(byPath.getValue("/api/bot/statusz"), sampleBot, fixedNow)
        assertEquals("up", (statusz["status"] as JsonPrimitive).content)
        assertEquals(60, (statusz["surface"] as JsonPrimitive).intOrNull)

        val serverTime = buildBotReadProbePayload(byPath.getValue("/api/bot/getServerTime"), sampleBot, fixedNow)
        assertEquals(fixedNow, (serverTime["serverTime"] as JsonPrimitive).longOrNull)

        val whoami = buildBotReadProbePayload(byPath.getValue("/api/bot/whoami"), sampleBot, fixedNow)
        assertEquals(sampleBot.name, (whoami["name"] as JsonPrimitive).content)
        assertEquals(sampleBot.username, (whoami["username"] as JsonPrimitive).content)
        assertEquals(sampleBot.enabled, (whoami["enabled"] as JsonPrimitive).booleanOrNull)

        val ping = buildBotReadProbePayload(byPath.getValue("/api/bot/ping"), sampleBot, fixedNow)
        assertEquals(fixedNow, (ping["ts"] as JsonPrimitive).longOrNull)

        val descWithNull = buildBotReadProbePayload(
            byPath.getValue("/api/bot/getMyDescription"),
            sampleBot.copy(description = null),
            fixedNow,
        )
        assertEquals("", (descWithNull["description"] as JsonPrimitive).content)
        val desc = buildBotReadProbePayload(byPath.getValue("/api/bot/getMyDescription"), sampleBot, fixedNow)
        assertEquals("Test desc", (desc["description"] as JsonPrimitive).content)

        val myName = buildBotReadProbePayload(byPath.getValue("/api/bot/getMyName"), sampleBot, fixedNow)
        assertEquals(sampleBot.id, (myName["botId"] as JsonPrimitive).content)
        assertEquals(sampleBot.name, (myName["name"] as JsonPrimitive).content)
        assertEquals(sampleBot.username, (myName["username"] as JsonPrimitive).content)
    }

    @Test
    fun `spec constructor rejects invalid prefix blank command and empty fields`() {
        val sampleField = BotReadProbeField("ok") { _, _ -> true }
        assertFailsWith<IllegalArgumentException> {
            BotReadProbeSpec("/api/wrong/ping", "ping", listOf(sampleField))
        }
        assertFailsWith<IllegalArgumentException> {
            BotReadProbeSpec("/api/bot/ping", "", listOf(sampleField))
        }
        assertFailsWith<IllegalArgumentException> {
            BotReadProbeSpec("/api/bot/ping", "ping", emptyList())
        }
    }
}
