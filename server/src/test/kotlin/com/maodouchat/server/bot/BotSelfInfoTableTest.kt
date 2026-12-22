package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_SELF_INFO_TABLE
import com.maodouchat.server.plugins.BotSelfInfoContext
import com.maodouchat.server.plugins.BotSelfInfoField
import com.maodouchat.server.plugins.BotSelfInfoSpec
import com.maodouchat.server.plugins.buildBotSelfInfoPayload
import com.maodouchat.server.repository.BotCommandDef
import com.maodouchat.server.repository.BotDto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Batch 34：`BOT_SELF_INFO_TABLE`（`me` / `getMe` / `health`）契约、字段顺序与渲染单测。 */
class BotSelfInfoTableTest {

    private val expectedMeKeys = listOf(
        "id",
        "name",
        "username",
        "description",
        "enabled",
        "webhookUrl",
        "commands",
        "canJoinGroups",
        "supportsInline",
        "canSendDocuments",
        "canSendVoice",
        "canReadGroupHistory",
        "mediaUploadEnabled",
        "groupPlayEnabled",
        "callsEnabled",
        "scheduledMessagesEnabled",
        "viewOnceEnabled",
        "liveLocationEnabled",
        "markdownEnabled",
        "typingIndicatorsEnabled",
        "readReceiptsEnabled",
        "presenceEnabled",
        "messageStarringEnabled",
        "chatExportEnabled",
        "messageForwardingEnabled",
        "globalSearchEnabled",
        "friendRequestsEnabled",
        "chatFoldersEnabled",
        "postsEnabled",
        "blockReportEnabled",
        "chatArchiveEnabled",
        "nearbyEnabled",
        "chatPinEnabled",
        "markedUnreadEnabled",
        "chatMuteEnabled",
        "disappearingMessagesEnabled",
        "chatLockEnabled",
        "messageEditEnabled",
        "messagePinEnabled",
        "messageRevokeEnabled",
        "pollsEnabled",
        "appLockEnabled",
        "chatDraftsEnabled",
        "groupInvitesEnabled",
        "mentionsEnabled",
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
        "reactionsEnabled",
        "stickersEnabled",
        "silentSendEnabled",
    )

    private val expectedGetMeKeys = listOf(
        "ok",
        "id",
        "name",
        "username",
        "description",
        "enabled",
        "webhookUrl",
        "commands",
        "markdownEnabled",
        "typingIndicatorsEnabled",
        "mediaUploadEnabled",
    )

    private val expectedHealthKeys = listOf(
        "ok",
        "botId",
        "enabled",
        "pendingUpdateCount",
        "webhookConfigured",
        "serverTime",
    )

    private val sampleCommands = listOf(
        BotCommandDef(command = "start", description = "Start the bot"),
        BotCommandDef(command = "help", description = "Show help"),
    )

    private val sampleBot = BotDto(
        id = "bot_self_1",
        ownerUserId = "user_1",
        name = "Self Info Bot",
        username = "self_info_bot",
        description = null,
        tokenPrefix = "mdc_bot",
        webhookUrl = null,
        enabled = true,
        createdAt = 1L,
        updatedAt = 2L,
    )

    @Test
    fun `table declares exactly three specs with expected paths and commands`() {
        assertEquals(3, BOT_SELF_INFO_TABLE.size)
        assertEquals(
            listOf(
                "/api/bot/me" to null,
                "/api/bot/getMe" to "getMe",
                "/api/bot/health" to "health",
            ),
            BOT_SELF_INFO_TABLE.map { it.path to it.command },
        )
        val byPath = BOT_SELF_INFO_TABLE.associateBy(BotSelfInfoSpec::path)
        assertNull(byPath.getValue("/api/bot/me").command)
        assertEquals("getMe", byPath.getValue("/api/bot/getMe").command)
        assertEquals("health", byPath.getValue("/api/bot/health").command)
    }

    @Test
    fun `needsCommands and needsPendingUpdates flags match original prefetch behavior`() {
        val byPath = BOT_SELF_INFO_TABLE.associateBy(BotSelfInfoSpec::path)

        val me = byPath.getValue("/api/bot/me")
        assertTrue(me.needsCommands)
        assertFalse(me.needsPendingUpdates)

        val getMe = byPath.getValue("/api/bot/getMe")
        assertTrue(getMe.needsCommands)
        assertFalse(getMe.needsPendingUpdates)

        val health = byPath.getValue("/api/bot/health")
        assertFalse(health.needsCommands)
        assertTrue(health.needsPendingUpdates)
    }

    @Test
    fun `me omits ok while getMe and health include ok with exact semantics`() {
        val byPath = BOT_SELF_INFO_TABLE.associateBy(BotSelfInfoSpec::path)
        val disabledBot = sampleBot.copy(enabled = false, webhookUrl = "https://example.com/hook")
        val ctx = BotSelfInfoContext(
            bot = disabledBot,
            serverTime = 123456789L,
            commands = sampleCommands,
            pendingUpdateCount = 9L,
        )

        val mePayload = buildBotSelfInfoPayload(byPath.getValue("/api/bot/me"), ctx)
        assertFalse("ok" in mePayload.keys, "/api/bot/me must not include ok")

        val getMePayload = buildBotSelfInfoPayload(byPath.getValue("/api/bot/getMe"), ctx)
        assertEquals(true, (getMePayload["ok"] as JsonPrimitive).booleanOrNull)

        val healthDisabledPayload = buildBotSelfInfoPayload(byPath.getValue("/api/bot/health"), ctx)
        assertEquals(false, (healthDisabledPayload["ok"] as JsonPrimitive).booleanOrNull)
        assertEquals(false, (healthDisabledPayload["enabled"] as JsonPrimitive).booleanOrNull)
        assertEquals(true, (healthDisabledPayload["webhookConfigured"] as JsonPrimitive).booleanOrNull)
        assertEquals(9L, (healthDisabledPayload["pendingUpdateCount"] as JsonPrimitive).longOrNull)
        assertEquals(123456789L, (healthDisabledPayload["serverTime"] as JsonPrimitive).longOrNull)

        val healthEnabledPayload = buildBotSelfInfoPayload(
            byPath.getValue("/api/bot/health"),
            ctx.copy(bot = sampleBot, pendingUpdateCount = 0L),
        )
        assertEquals(true, (healthEnabledPayload["ok"] as JsonPrimitive).booleanOrNull)
        assertEquals(false, (healthEnabledPayload["webhookConfigured"] as JsonPrimitive).booleanOrNull)
        assertEquals(0L, (healthEnabledPayload["pendingUpdateCount"] as JsonPrimitive).longOrNull)
    }

    @Test
    fun `buildBotSelfInfoPayload preserves exact field count and key order for all three routes`() {
        val byPath = BOT_SELF_INFO_TABLE.associateBy(BotSelfInfoSpec::path)
        val ctx = BotSelfInfoContext(
            bot = sampleBot.copy(description = "Desc", webhookUrl = "https://example.com/wh"),
            serverTime = 42L,
            commands = sampleCommands,
            pendingUpdateCount = 3L,
        )

        val mePayload = buildBotSelfInfoPayload(byPath.getValue("/api/bot/me"), ctx)
        assertEquals(90, expectedMeKeys.size)
        assertEquals(expectedMeKeys, mePayload.keys.toList())
        assertEquals("bot_self_1", (mePayload["id"] as JsonPrimitive).content)
        assertEquals("Self Info Bot", (mePayload["name"] as JsonPrimitive).content)
        assertEquals("self_info_bot", (mePayload["username"] as JsonPrimitive).content)
        assertEquals("Desc", (mePayload["description"] as JsonPrimitive).content)
        assertEquals(true, (mePayload["enabled"] as JsonPrimitive).booleanOrNull)
        assertEquals("https://example.com/wh", (mePayload["webhookUrl"] as JsonPrimitive).content)
        assertEquals(true, (mePayload["canJoinGroups"] as JsonPrimitive).booleanOrNull)
        assertEquals(false, (mePayload["supportsInline"] as JsonPrimitive).booleanOrNull)
        assertEquals(true, (mePayload["canReadGroupHistory"] as JsonPrimitive).booleanOrNull)

        val getMePayload = buildBotSelfInfoPayload(byPath.getValue("/api/bot/getMe"), ctx)
        assertEquals(11, expectedGetMeKeys.size)
        assertEquals(expectedGetMeKeys, getMePayload.keys.toList())
        assertEquals("Desc", (getMePayload["description"] as JsonPrimitive).content)
        assertEquals("https://example.com/wh", (getMePayload["webhookUrl"] as JsonPrimitive).content)

        val healthPayload = buildBotSelfInfoPayload(byPath.getValue("/api/bot/health"), ctx)
        assertEquals(6, expectedHealthKeys.size)
        assertEquals(expectedHealthKeys, healthPayload.keys.toList())
        assertEquals("bot_self_1", (healthPayload["botId"] as JsonPrimitive).content)
        assertEquals(3L, (healthPayload["pendingUpdateCount"] as JsonPrimitive).longOrNull)
        assertEquals(true, (healthPayload["webhookConfigured"] as JsonPrimitive).booleanOrNull)
        assertEquals(42L, (healthPayload["serverTime"] as JsonPrimitive).longOrNull)
    }

    @Test
    fun `commands renders as JsonArray of command-description in me and encoded JsonElement in getMe`() {
        val byPath = BOT_SELF_INFO_TABLE.associateBy(BotSelfInfoSpec::path)
        val ctx = BotSelfInfoContext(
            bot = sampleBot,
            serverTime = 100L,
            commands = sampleCommands,
            pendingUpdateCount = 0L,
        )

        val meCommands = buildBotSelfInfoPayload(byPath.getValue("/api/bot/me"), ctx)["commands"]
        assertTrue(meCommands is JsonArray, "me.commands must be a JsonArray")
        assertEquals(2, meCommands.size)
        val firstObj = meCommands[0] as JsonObject
        assertEquals(listOf("command", "description"), firstObj.keys.toList())
        assertEquals("start", (firstObj["command"] as JsonPrimitive).content)
        assertEquals("Start the bot", (firstObj["description"] as JsonPrimitive).content)
        val secondObj = meCommands[1] as JsonObject
        assertEquals(listOf("command", "description"), secondObj.keys.toList())
        assertEquals("help", (secondObj["command"] as JsonPrimitive).content)
        assertEquals("Show help", (secondObj["description"] as JsonPrimitive).content)

        val getMeCommands = buildBotSelfInfoPayload(byPath.getValue("/api/bot/getMe"), ctx)["commands"]
        val expectedEncoded = Json.encodeToJsonElement(serializer<List<BotCommandDef>>(), sampleCommands)
        assertEquals(expectedEncoded, getMeCommands)

        // Null description and webhookUrl coerce to empty strings in both me and getMe.
        val meNulls = buildBotSelfInfoPayload(byPath.getValue("/api/bot/me"), ctx)
        assertEquals("", (meNulls["description"] as JsonPrimitive).content)
        assertEquals("", (meNulls["webhookUrl"] as JsonPrimitive).content)
        val getMeNulls = buildBotSelfInfoPayload(byPath.getValue("/api/bot/getMe"), ctx)
        assertEquals("", (getMeNulls["description"] as JsonPrimitive).content)
        assertEquals("", (getMeNulls["webhookUrl"] as JsonPrimitive).content)
    }

    @Test
    fun `buildBotSelfInfoPayload handles supported scalar types and rejects unsupported types`() {
        val supportedSpec = BotSelfInfoSpec(
            path = "/api/bot/me",
            command = null,
            fields = listOf(
                BotSelfInfoField("n") { null },
                BotSelfInfoField("b") { true },
                BotSelfInfoField("i") { 7 },
                BotSelfInfoField("l") { 99L },
                BotSelfInfoField("s") { "ok" },
                BotSelfInfoField("j") { JsonArray(listOf(JsonPrimitive("x"))) },
            ),
        )
        val ctx = BotSelfInfoContext(bot = sampleBot, serverTime = 1L)
        val payload = buildBotSelfInfoPayload(supportedSpec, ctx)
        assertEquals(JsonNull, payload["n"])
        assertEquals(true, (payload["b"] as JsonPrimitive).booleanOrNull)
        assertEquals(7, (payload["i"] as JsonPrimitive).content.toInt())
        assertEquals(99L, (payload["l"] as JsonPrimitive).longOrNull)
        assertEquals("ok", (payload["s"] as JsonPrimitive).content)
        assertTrue(payload["j"] is JsonArray)

        val unsupportedSpec = BotSelfInfoSpec(
            path = "/api/bot/me",
            command = null,
            fields = listOf(BotSelfInfoField("bad") { 1.5 }),
        )
        assertFailsWith<IllegalStateException> {
            buildBotSelfInfoPayload(unsupportedSpec, ctx)
        }
    }
}
