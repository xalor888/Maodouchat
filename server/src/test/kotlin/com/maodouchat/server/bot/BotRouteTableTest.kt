package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_BOOLEAN_PROBE_ROUTES
import com.maodouchat.server.plugins.BOT_FLAG_PROBE_ROUTES
import com.maodouchat.server.plugins.BOT_HEALTHZ_PROBE_ROUTES
import com.maodouchat.server.plugins.BOT_PROBE_ROUTES
import com.maodouchat.server.plugins.BOT_ROUTE_TABLE
import com.maodouchat.server.plugins.BOT_RUNTIME_FLAG_PROJECTION_ROUTES
import com.maodouchat.server.plugins.BotRouteKind
import com.maodouchat.server.plugins.BotRouteSpec
import com.maodouchat.server.plugins.SUPPORTED_BOT_RUNTIME_FLAGS
import com.maodouchat.server.plugins.buildBotRoutePayload
import com.maodouchat.server.plugins.readBotRuntimeFlag
import io.ktor.http.HttpMethod
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BotRouteTableTest {

    @Test
    fun `table has no duplicate paths and every path uses api bot prefix`() {
        val paths = BOT_ROUTE_TABLE.map(BotRouteSpec::path)
        assertEquals(paths.size, paths.toSet().size, "BOT_ROUTE_TABLE contains duplicate paths")
        BOT_ROUTE_TABLE.forEach { spec ->
            assertTrue(spec.path.startsWith("/api/bot/"), "Unexpected prefix for ${spec.path}")
            assertEquals(HttpMethod.Get, spec.method, "Unexpected method for ${spec.path}")
            assertEquals(spec.path.removePrefix("/api/bot/"), spec.command, "Command drift for ${spec.path}")
        }
        assertEquals(8, BOT_BOOLEAN_PROBE_ROUTES.size)
        assertEquals(19, BOT_HEALTHZ_PROBE_ROUTES.size)
        assertEquals(20, BOT_FLAG_PROBE_ROUTES.size)
        assertEquals(47, BOT_PROBE_ROUTES.size)
        assertEquals(15, BOT_RUNTIME_FLAG_PROJECTION_ROUTES.size)
        assertEquals(62, BOT_ROUTE_TABLE.size)
    }

    @Test
    fun `table covers every consolidated probe and projection route`() {
        val byPath = BOT_ROUTE_TABLE.associateBy { it.path.removePrefix("/api/bot/") }

        val expectedBooleanSignals = mapOf(
            "readyz" to "ready",
            "alivez" to "alive",
            "heartbeatz" to "heartbeat",
            "pulsez" to "pulse",
            "tickz" to "tick",
            "tockz" to "tock",
            "clangz" to "clang",
            "dingz" to "ding",
        )
        expectedBooleanSignals.forEach { (name, signal) ->
            val spec = byPath[name] ?: error("Missing boolean probe: $name")
            assertEquals(BotRouteKind.BOOLEAN_PROBE, spec.kind, name)
            assertEquals(signal, spec.signal, name)
            assertEquals(60, spec.surface, name)
        }

        val expectedHealthz = mapOf(
            "buzzz" to (60 to "buzz"),
            "chimez" to (60 to "chime"),
            "ringz" to (60 to "ring"),
            "beepz" to (60 to "beep"),
            "pushz" to (60 to "push"),
            "quietz" to (60 to "quiet"),
            "fealz" to (60 to "feel"),
            "slidez" to (60 to "slide"),
            "leakz" to (60 to "leak"),
            "vaultz" to (61 to "vault"),
            "sealz" to (62 to "seal"),
            "markz" to (63 to "mark"),
            "linkz" to (64 to "link"),
            "privz" to (65 to "priv"),
            "metaz" to (66 to "meta"),
            "typtz" to (67 to "typing"),
            "redz" to (68 to "read"),
            "presz" to (69 to "presence"),
            "lastsz" to (70 to "lastseen"),
        )
        expectedHealthz.forEach { (name, pair) ->
            val spec = byPath[name] ?: error("Missing healthz probe: $name")
            assertEquals(BotRouteKind.HEALTHZ, spec.kind, name)
            assertEquals(pair.first, spec.surface, name)
            assertEquals(pair.second, spec.ping, name)
        }

        val expectedFlagProbes = mapOf(
            "getCallMediaFlags" to (60 to listOf("callsEnabled", "voiceCallEnabled", "videoCallEnabled", "gifSendEnabled")),
            "getAppearanceFlags" to (60 to listOf("chatWallpaperEnabled", "chatFontScaleEnabled", "voiceCallEnabled", "videoCallEnabled")),
            "getNotifyFlags" to (60 to listOf("unreadPriorityEnabled", "ringtoneEnabled", "chatWallpaperEnabled", "chatFontScaleEnabled")),
            "getAlertMediaFlags" to (60 to listOf("notificationSoundEnabled", "notificationPreviewEnabled", "unreadPriorityEnabled", "ringtoneEnabled")),
            "getPushFlags" to (60 to listOf("pushNotificationsEnabled", "taskRemindersEnabled", "notificationSoundEnabled", "notificationPreviewEnabled")),
            "getQuietFlags" to (60 to listOf("dndEnabled", "pushNotificationsEnabled", "taskRemindersEnabled")),
            "getFeelFlags" to (60 to listOf("inAppSoundsEnabled", "hapticsEnabled", "dndEnabled")),
            "getMotionFlags" to (60 to listOf("chatAnimationsEnabled", "navTransitionsEnabled", "inAppSoundsEnabled", "hapticsEnabled")),
            "getCaptureShieldFlags" to (60 to listOf("screenshotDetectEnabled", "recentsExclusionEnabled", "screenSecureRuntimeEnabled", "captureAlertEnabled")),
            "getSecretLeakFlags" to (60 to listOf("secretCopyBlockEnabled", "secretMediaExportBlockEnabled", "screenshotDetectEnabled", "recentsExclusionEnabled")),
            "getSecretVaultFlags" to (61 to listOf("secretForwardBlockEnabled", "secretChatExportBlockEnabled", "secretCopyBlockEnabled", "secretMediaExportBlockEnabled")),
            "getSealedCryptoFlags" to (62 to listOf("sealedSenderEnabled", "pqxdhPreview", "secretChatEnabled")),
            "getMarkPrivacyFlags" to (63 to listOf("secretAutoDisappearEnabled", "blindWatermarkEnabled")),
            "getLinkPrivacyFlags" to (64 to listOf("secretLinkPreviewBlockEnabled", "secretExternalLinkBlockEnabled", "linkPreviewEnabled")),
            "getNotifyPrivacyFlags" to (65 to listOf("secretNotifPreviewBlockEnabled", "secretListPreviewBlockEnabled", "secretReactionBlockEnabled", "secretStarBlockEnabled", "notificationPreviewEnabled")),
            "getSecretMetaFlags" to (66 to listOf("secretReactionBlockEnabled", "secretStarBlockEnabled", "reactionsEnabled", "messageStarringEnabled")),
            "getSecretTypingFlags" to (67 to listOf("secretTypingBlockEnabled", "typingIndicatorsEnabled")),
            "getSecretReadReceiptFlags" to (68 to listOf("secretReadReceiptBlockEnabled", "readReceiptsEnabled")),
            "getSecretPresenceFlags" to (69 to listOf("secretPresenceBlockEnabled", "presenceEnabled")),
            "getSecretLastSeenFlags" to (70 to listOf("secretLastSeenBlockEnabled", "presenceEnabled")),
        )
        expectedFlagProbes.forEach { (name, pair) ->
            val spec = byPath[name] ?: error("Missing flag probe: $name")
            assertEquals(BotRouteKind.FLAG_PROBE, spec.kind, name)
            assertEquals(pair.first, spec.surface, name)
            assertEquals(pair.second, spec.flags.map { it.name }, name)
        }

        val expectedProjectionSizes = mapOf(
            "getRuntimeFlags" to 63,
            "getMuteArchiveFlags" to 58,
            "getPrivacyFlags" to 57,
            "getMessagePolicyFlags" to 54,
            "getEngagementFlags" to 52,
            "getComposerFlags" to 50,
            "getSocialFlags" to 49,
            "getIdentityFlags" to 44,
            "getMediaFlags" to 42,
            "getLocationFlags" to 6,
            "getPrivacySecureFlags" to 6,
            "getMediaSendFlags" to 6,
            "getMediaPrivacyFlags" to 8,
            "getFeatureMatrix" to 63,
            "getPublicStatus" to 64,
        )
        expectedProjectionSizes.forEach { (name, expectedSize) ->
            val spec = byPath[name] ?: error("Missing flag projection: $name")
            assertEquals(BotRouteKind.FLAG_PROJECTION, spec.kind, name)
            val payload = buildBotRoutePayload(spec, botId = "bot_test", serverTime = 123456L) { true }
            assertEquals(expectedSize, payload.size, name)
        }
    }

    @Test
    fun `every declared flag name is supported by readBotRuntimeFlag`() {
        val probeFlags = BOT_FLAG_PROBE_ROUTES.flatMap { spec -> spec.flags.map { it.name } }.toSet()
        val projectionFlags = BOT_RUNTIME_FLAG_PROJECTION_ROUTES.flatMap { it.flagNames }.toSet()
        val allFlags = probeFlags + projectionFlags
        assertTrue(allFlags.isNotEmpty(), "Expected declared bot runtime flags")
        val unsupported = (allFlags - SUPPORTED_BOT_RUNTIME_FLAGS).sorted()
        assertEquals(emptyList(), unsupported, "Flags missing from readBotRuntimeFlag: $unsupported")
        assertFailsWith<IllegalStateException> {
            readBotRuntimeFlag("__nonexistent_bot_flag__")
        }
    }

    @Test
    fun `payload rendering matches legacy JSON shape for every route kind`() {
        val botId = "bot_42"
        val now = 1_700_000_000_000L
        val stubReader: (String) -> Boolean = { name -> name.hashCode() % 2 == 0 }
        val byPath = BOT_ROUTE_TABLE.associateBy { it.path.removePrefix("/api/bot/") }

        // BOOLEAN_PROBE
        val readyz = buildBotRoutePayload(byPath.getValue("readyz"), botId, now, stubReader)
        val expectedReadyz = buildJsonObject {
            put("ok", true)
            put("ready", true)
            put("botId", botId)
            put("surface", 60)
            put("serverTime", now)
        }
        assertEquals(expectedReadyz, readyz)
        assertEquals(expectedReadyz.keys.toList(), readyz.keys.toList())

        // HEALTHZ
        val buzzz = buildBotRoutePayload(byPath.getValue("buzzz"), botId, now, stubReader)
        val expectedBuzzz = buildJsonObject {
            put("ok", true)
            put("botId", botId)
            put("surface", 60)
            put("ping", "buzz")
        }
        assertEquals(expectedBuzzz, buzzz)
        assertEquals(expectedBuzzz.keys.toList(), buzzz.keys.toList())

        // FLAG_PROBE
        val callMediaSpec = byPath.getValue("getCallMediaFlags")
        val callMedia = buildBotRoutePayload(callMediaSpec, botId, now, stubReader)
        val expectedCallMedia = buildJsonObject {
            put("ok", true)
            put("botId", botId)
            callMediaSpec.flags.forEach { flag -> put(flag.name, stubReader(flag.name)) }
            put("surface", 60)
        }
        assertEquals(expectedCallMedia, callMedia)
        assertEquals(expectedCallMedia.keys.toList(), callMedia.keys.toList())

        // FLAG_PROJECTION
        val locationSpec = byPath.getValue("getLocationFlags")
        val location = buildBotRoutePayload(locationSpec, botId, now, stubReader)
        val expectedLocation = buildJsonObject {
            put("ok", true)
            locationSpec.flagNames.forEach { name -> put(name, stubReader(name)) }
            put("serverTime", now)
        }
        assertEquals(expectedLocation, location)
        assertEquals(expectedLocation.keys.toList(), location.keys.toList())

        // Value-type sanity across all 62 entries
        BOT_ROUTE_TABLE.forEach { spec ->
            val payload = buildBotRoutePayload(spec, botId, now, stubReader)
            assertEquals(true, (payload["ok"] as JsonPrimitive).booleanOrNull, spec.path)
            when (spec.kind) {
                BotRouteKind.BOOLEAN_PROBE -> {
                    assertEquals(true, (payload[spec.signal] as JsonPrimitive).booleanOrNull, spec.path)
                    assertEquals(botId, (payload["botId"] as JsonPrimitive).content, spec.path)
                    assertEquals(spec.surface, (payload["surface"] as JsonPrimitive).intOrNull, spec.path)
                    assertEquals(now, (payload["serverTime"] as JsonPrimitive).longOrNull, spec.path)
                }
                BotRouteKind.HEALTHZ -> {
                    assertEquals(botId, (payload["botId"] as JsonPrimitive).content, spec.path)
                    assertEquals(spec.surface, (payload["surface"] as JsonPrimitive).intOrNull, spec.path)
                    assertEquals(spec.ping, (payload["ping"] as JsonPrimitive).content, spec.path)
                }
                BotRouteKind.FLAG_PROBE -> {
                    assertEquals(botId, (payload["botId"] as JsonPrimitive).content, spec.path)
                    assertEquals(spec.surface, (payload["surface"] as JsonPrimitive).intOrNull, spec.path)
                    spec.flags.forEach { flag ->
                        assertEquals(stubReader(flag.name), (payload[flag.name] as JsonPrimitive).booleanOrNull, spec.path)
                    }
                }
                BotRouteKind.FLAG_PROJECTION -> {
                    assertEquals(now, (payload["serverTime"] as JsonPrimitive).longOrNull, spec.path)
                    spec.flagNames.forEach { name ->
                        assertEquals(stubReader(name), (payload[name] as JsonPrimitive).booleanOrNull, spec.path)
                    }
                }
            }
        }
    }

    @Test
    fun `spec constructor rejects invalid prefix and missing kind fields`() {
        assertFailsWith<IllegalArgumentException> {
            BotRouteSpec(HttpMethod.Get, "/api/wrong/readyz", "readyz", BotRouteKind.BOOLEAN_PROBE, signal = "ready", surface = 60)
        }
        assertFailsWith<IllegalArgumentException> {
            BotRouteSpec(HttpMethod.Get, "/api/bot/readyz", "readyz", BotRouteKind.BOOLEAN_PROBE, surface = 60)
        }
        assertFailsWith<IllegalArgumentException> {
            BotRouteSpec(HttpMethod.Get, "/api/bot/buzzz", "buzzz", BotRouteKind.HEALTHZ, surface = 60)
        }
        assertFailsWith<IllegalArgumentException> {
            BotRouteSpec(HttpMethod.Get, "/api/bot/getCallMediaFlags", "getCallMediaFlags", BotRouteKind.FLAG_PROBE, surface = 60)
        }
        assertFailsWith<IllegalArgumentException> {
            BotRouteSpec(HttpMethod.Get, "/api/bot/getLocationFlags", "getLocationFlags", BotRouteKind.FLAG_PROJECTION)
        }
    }
}
