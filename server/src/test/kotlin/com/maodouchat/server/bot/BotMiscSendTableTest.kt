package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_MISC_CHECKLIST_SEND_KINDS
import com.maodouchat.server.plugins.BOT_MISC_CONTACT_SEND_KINDS
import com.maodouchat.server.plugins.BOT_MISC_FORMAT_SEND_KINDS
import com.maodouchat.server.plugins.BOT_MISC_GEO_SEND_KINDS
import com.maodouchat.server.plugins.BOT_MISC_SEND_TABLE
import com.maodouchat.server.plugins.BotMiscSendFields
import com.maodouchat.server.plugins.BotMiscSendGuard
import com.maodouchat.server.plugins.BotMiscSendKind
import com.maodouchat.server.plugins.BotMiscSendParseResult
import com.maodouchat.server.plugins.BotMiscSendSpec
import com.maodouchat.server.plugins.buildBotMiscSendResponse
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BotMiscSendTableTest {

    private data class ExpectedMiscSend(
        val path: String,
        val command: String,
        val kind: BotMiscSendKind,
        val guardErrors: List<String>,
        val messageType: String,
        val responseKeys: List<String>,
    )

    private val expectedEntries = listOf(
        ExpectedMiscSend(
            path = "/api/bot/sendCode",
            command = "sendCode",
            kind = BotMiscSendKind.CODE,
            guardErrors = listOf("markdown disabled by admin"),
            messageType = "MARKDOWN",
            responseKeys = listOf("ok", "messageId", "type"),
        ),
        ExpectedMiscSend(
            path = "/api/bot/sendQuote",
            command = "sendQuote",
            kind = BotMiscSendKind.QUOTE,
            guardErrors = listOf("markdown disabled by admin"),
            messageType = "MARKDOWN",
            responseKeys = listOf("ok", "messageId", "type"),
        ),
        ExpectedMiscSend(
            path = "/api/bot/sendChecklist",
            command = "sendChecklist",
            kind = BotMiscSendKind.CHECKLIST,
            guardErrors = listOf("markdown disabled by admin"),
            messageType = "MARKDOWN",
            responseKeys = listOf("ok", "messageId", "type", "items"),
        ),
        ExpectedMiscSend(
            path = "/api/bot/sendLocation",
            command = "sendLocation",
            kind = BotMiscSendKind.LOCATION,
            guardErrors = listOf("static_location_disabled"),
            messageType = "LOCATION",
            responseKeys = listOf("ok", "messageId", "latitude", "longitude"),
        ),
        ExpectedMiscSend(
            path = "/api/bot/sendVenue",
            command = "sendVenue",
            kind = BotMiscSendKind.VENUE,
            guardErrors = listOf("static_location_disabled"),
            messageType = "LOCATION",
            responseKeys = listOf("ok", "messageId", "latitude", "longitude", "title"),
        ),
        ExpectedMiscSend(
            path = "/api/bot/sendContact",
            command = "sendContact",
            kind = BotMiscSendKind.CONTACT,
            guardErrors = listOf("contact_card_disabled"),
            messageType = "TEXT",
            responseKeys = listOf("ok", "messageId"),
        ),
    )

    @Test
    fun `table contains all 6 unique paths and kinds with no duplicates`() {
        assertEquals(6, BOT_MISC_SEND_TABLE.size)
        val paths = BOT_MISC_SEND_TABLE.map(BotMiscSendSpec::path)
        val commands = BOT_MISC_SEND_TABLE.map(BotMiscSendSpec::command)
        val kinds = BOT_MISC_SEND_TABLE.map(BotMiscSendSpec::kind)
        assertEquals(expectedEntries.map(ExpectedMiscSend::path), paths)
        assertEquals(paths.size, paths.toSet().size)
        assertEquals(commands.size, commands.toSet().size)
        assertEquals(BotMiscSendKind.entries.toSet(), kinds.toSet())
        assertEquals(
            BotMiscSendKind.entries.toSet(),
            BOT_MISC_FORMAT_SEND_KINDS +
                BOT_MISC_CHECKLIST_SEND_KINDS +
                BOT_MISC_GEO_SEND_KINDS +
                BOT_MISC_CONTACT_SEND_KINDS,
        )
    }

    @Test
    fun `each spec matches path command kind guards messageType and responseKeys`() {
        val byPath = BOT_MISC_SEND_TABLE.associateBy(BotMiscSendSpec::path)
        expectedEntries.forEach { expected ->
            val spec = assertNotNull(byPath[expected.path], "missing spec for ${expected.path}")
            assertEquals(expected.command, spec.command, expected.path)
            assertEquals(expected.kind, spec.kind, expected.path)
            assertEquals(expected.guardErrors.size, spec.guards.size, expected.path)
            assertEquals(expected.guardErrors, spec.guards.map(BotMiscSendGuard::error), expected.path)
            assertEquals(expected.messageType, spec.messageType, expected.path)
            assertEquals(expected.responseKeys, spec.responseKeys, expected.path)
        }
    }

    @Test
    fun `guard error and messageType distributions match contract`() {
        val guardCounts = BOT_MISC_SEND_TABLE
            .flatMap { it.guards.map(BotMiscSendGuard::error) }
            .groupingBy { it }
            .eachCount()
        assertEquals(
            mapOf(
                "markdown disabled by admin" to 3,
                "static_location_disabled" to 2,
                "contact_card_disabled" to 1,
            ),
            guardCounts,
        )

        val typeCounts = BOT_MISC_SEND_TABLE
            .groupingBy(BotMiscSendSpec::messageType)
            .eachCount()
        assertEquals(
            mapOf(
                "MARKDOWN" to 3,
                "LOCATION" to 2,
                "TEXT" to 1,
            ),
            typeCounts,
        )
    }

    @Test
    fun `parse returns Missing for incomplete inputs across all 6 specs`() {
        val byKind = BOT_MISC_SEND_TABLE.associateBy(BotMiscSendSpec::kind)
        val empty = buildJsonObject {}

        assertEquals(
            BotMiscSendParseResult.Missing("chatId/code required"),
            assertNotNull(byKind[BotMiscSendKind.CODE]).parse(empty),
        )
        assertEquals(
            BotMiscSendParseResult.Missing("chatId/quote required"),
            assertNotNull(byKind[BotMiscSendKind.QUOTE]).parse(empty),
        )
        assertEquals(
            BotMiscSendParseResult.Missing("chatId/items required"),
            assertNotNull(byKind[BotMiscSendKind.CHECKLIST]).parse(empty),
        )
        assertEquals(
            BotMiscSendParseResult.Missing("chatId/latitude/longitude required"),
            assertNotNull(byKind[BotMiscSendKind.LOCATION]).parse(empty),
        )
        assertEquals(
            BotMiscSendParseResult.Missing("chatId/latitude/longitude/title required"),
            assertNotNull(byKind[BotMiscSendKind.VENUE]).parse(empty),
        )
        assertEquals(
            BotMiscSendParseResult.Missing("chatId and contact fields required"),
            assertNotNull(byKind[BotMiscSendKind.CONTACT]).parse(empty),
        )
    }

    @Test
    fun `parse returns InvalidCoordinates for out of range location and venue`() {
        val byKind = BOT_MISC_SEND_TABLE.associateBy(BotMiscSendSpec::kind)

        val badLocation = buildJsonObject {
            put("chatId", "c1")
            put("latitude", 95.0)
            put("longitude", 120.0)
        }
        assertEquals(
            BotMiscSendParseResult.InvalidCoordinates("invalid coordinates"),
            assertNotNull(byKind[BotMiscSendKind.LOCATION]).parse(badLocation),
        )

        val badVenue = buildJsonObject {
            put("chatId", "c1")
            put("latitude", 31.2)
            put("longitude", 200.0)
            put("title", "Cafe")
        }
        assertEquals(
            BotMiscSendParseResult.InvalidCoordinates("invalid coordinates"),
            assertNotNull(byKind[BotMiscSendKind.VENUE]).parse(badVenue),
        )
    }

    @Test
    fun `parse returns Ok with normalized fields for valid inputs`() {
        val byKind = BOT_MISC_SEND_TABLE.associateBy(BotMiscSendSpec::kind)

        val codeRes = assertIs<BotMiscSendParseResult.Ok>(
            assertNotNull(byKind[BotMiscSendKind.CODE]).parse(
                buildJsonObject {
                    put("chatId", "c1")
                    put("code", "val x = 1")
                    put("language", "kotlin")
                },
            ),
        )
        assertEquals(BotMiscSendFields(chatId = "c1", text = "val x = 1", secondary = "kotlin"), codeRes.fields)

        val quoteRes = assertIs<BotMiscSendParseResult.Ok>(
            assertNotNull(byKind[BotMiscSendKind.QUOTE]).parse(
                buildJsonObject {
                    put("chatId", "c1")
                    put("quote", "hello\nworld")
                    put("note", "src")
                },
            ),
        )
        assertEquals(BotMiscSendFields(chatId = "c1", text = "hello\nworld", secondary = "src"), quoteRes.fields)

        val checklistRes = assertIs<BotMiscSendParseResult.Ok>(
            assertNotNull(byKind[BotMiscSendKind.CHECKLIST]).parse(
                buildJsonObject {
                    put("chatId", "c1")
                    put("title", "Todo")
                    put("items", JsonArray(listOf(JsonPrimitive("a"), JsonPrimitive(" b "))))
                },
            ),
        )
        assertEquals(
            BotMiscSendFields(chatId = "c1", title = "Todo", items = listOf("a", "b")),
            checklistRes.fields,
        )

        val locationRes = assertIs<BotMiscSendParseResult.Ok>(
            assertNotNull(byKind[BotMiscSendKind.LOCATION]).parse(
                buildJsonObject {
                    put("chatId", "c1")
                    put("lat", 31.23)
                    put("lng", 121.47)
                    put("title", "Shanghai")
                },
            ),
        )
        assertEquals(
            BotMiscSendFields(chatId = "c1", latitude = 31.23, longitude = 121.47, title = "Shanghai"),
            locationRes.fields,
        )

        val venueRes = assertIs<BotMiscSendParseResult.Ok>(
            assertNotNull(byKind[BotMiscSendKind.VENUE]).parse(
                buildJsonObject {
                    put("chatId", "c1")
                    put("latitude", 39.9)
                    put("longitude", 116.4)
                    put("title", "Park")
                    put("address", "Road 1")
                },
            ),
        )
        assertEquals(
            BotMiscSendFields(chatId = "c1", latitude = 39.9, longitude = 116.4, title = "Park", secondary = "Road 1"),
            venueRes.fields,
        )

        val contactRes = assertIs<BotMiscSendParseResult.Ok>(
            assertNotNull(byKind[BotMiscSendKind.CONTACT]).parse(
                buildJsonObject {
                    put("chatId", "c1")
                    put("name", "Alice")
                    put("phone", "+8613800000000")
                    put("userId", "u1")
                },
            ),
        )
        assertEquals(
            BotMiscSendFields(chatId = "c1", text = "Alice", secondary = "+8613800000000", userId = "u1"),
            contactRes.fields,
        )
    }

    @Test
    fun `buildBotMiscSendResponse preserves exact key order and field types`() {
        val byKind = BOT_MISC_SEND_TABLE.associateBy(BotMiscSendSpec::kind)

        val codeResp = buildBotMiscSendResponse(
            spec = assertNotNull(byKind[BotMiscSendKind.CODE]),
            messageId = "bot_1",
            fields = BotMiscSendFields(chatId = "c1", text = "x"),
        )
        assertEquals(listOf("ok", "messageId", "type"), codeResp.keys.toList())
        assertEquals(true, (codeResp["ok"] as JsonPrimitive).booleanOrNull)
        assertEquals("bot_1", (codeResp["messageId"] as JsonPrimitive).contentOrNull)
        assertEquals("MARKDOWN", (codeResp["type"] as JsonPrimitive).contentOrNull)

        val checklistResp = buildBotMiscSendResponse(
            spec = assertNotNull(byKind[BotMiscSendKind.CHECKLIST]),
            messageId = "bot_2",
            fields = BotMiscSendFields(chatId = "c1", title = "T", items = listOf("a", "b")),
        )
        assertEquals(listOf("ok", "messageId", "type", "items"), checklistResp.keys.toList())
        assertEquals(2, (checklistResp["items"] as JsonPrimitive).intOrNull)

        val locationResp = buildBotMiscSendResponse(
            spec = assertNotNull(byKind[BotMiscSendKind.LOCATION]),
            messageId = "bot_3",
            fields = BotMiscSendFields(chatId = "c1", latitude = 31.23, longitude = 121.47),
        )
        assertEquals(listOf("ok", "messageId", "latitude", "longitude"), locationResp.keys.toList())
        assertTrue("type" !in locationResp)
        assertEquals(31.23, (locationResp["latitude"] as JsonPrimitive).doubleOrNull)
        assertEquals(121.47, (locationResp["longitude"] as JsonPrimitive).doubleOrNull)

        val venueResp = buildBotMiscSendResponse(
            spec = assertNotNull(byKind[BotMiscSendKind.VENUE]),
            messageId = "bot_4",
            fields = BotMiscSendFields(chatId = "c1", latitude = 39.9, longitude = 116.4, title = "Park"),
        )
        assertEquals(listOf("ok", "messageId", "latitude", "longitude", "title"), venueResp.keys.toList())
        assertEquals("Park", (venueResp["title"] as JsonPrimitive).contentOrNull)

        val contactResp = buildBotMiscSendResponse(
            spec = assertNotNull(byKind[BotMiscSendKind.CONTACT]),
            messageId = "bot_5",
            fields = BotMiscSendFields(chatId = "c1", text = "Alice"),
        )
        assertEquals(listOf("ok", "messageId"), contactResp.keys.toList())
    }

    @Test
    fun `buildContent delegates faithfully to original builders`() {
        val byKind = BOT_MISC_SEND_TABLE.associateBy(BotMiscSendSpec::kind)

        assertEquals(
            "```kotlin\nval x = 1\n```",
            assertNotNull(byKind[BotMiscSendKind.CODE]).buildContent(
                BotMiscSendFields(chatId = "c1", text = "val x = 1", secondary = "kotlin"),
            ),
        )
        assertEquals(
            "> line1\n> line2\n\nsrc",
            assertNotNull(byKind[BotMiscSendKind.QUOTE]).buildContent(
                BotMiscSendFields(chatId = "c1", text = "line1\nline2", secondary = "src"),
            ),
        )
        assertEquals(
            "**Todo**\n- [ ] a\n- [ ] b",
            assertNotNull(byKind[BotMiscSendKind.CHECKLIST]).buildContent(
                BotMiscSendFields(chatId = "c1", title = "Todo", items = listOf("a", "b")),
            ),
        )
        assertEquals(
            "\uD83D\uDCCD Shanghai 31.230000,121.470000\n[location:31.23,121.47]",
            assertNotNull(byKind[BotMiscSendKind.LOCATION]).buildContent(
                BotMiscSendFields(chatId = "c1", latitude = 31.23, longitude = 121.47, title = "Shanghai"),
            ),
        )
        assertEquals(
            "\uD83D\uDCCC A|B\nRoad 1\n39.900000,116.400000\n[venue:39.9,116.4|A/B]",
            assertNotNull(byKind[BotMiscSendKind.VENUE]).buildContent(
                BotMiscSendFields(chatId = "c1", latitude = 39.9, longitude = 116.4, title = "A|B", secondary = "Road 1"),
            ),
        )
        assertEquals(
            "\uD83D\uDC64 Alice +86138\n[contactUser:u1]\n[contactPhone:+86138]",
            assertNotNull(byKind[BotMiscSendKind.CONTACT]).buildContent(
                BotMiscSendFields(chatId = "c1", text = "Alice", secondary = "+86138", userId = "u1"),
            ),
        )
    }
}
