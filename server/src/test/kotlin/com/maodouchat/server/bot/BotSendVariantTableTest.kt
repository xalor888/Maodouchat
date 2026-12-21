package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_SEND_VARIANT_TABLE
import com.maodouchat.server.plugins.BotSendVariantKind
import com.maodouchat.server.plugins.BotSendVariantSpec
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BotSendVariantTableTest {

    private data class ExpectedSendVariant(
        val kind: BotSendVariantKind,
        val path: String,
        val command: String,
        val disabledError: String,
        val missingRequiredError: String,
        val fixedMessageType: String?,
        val responseKeys: List<String>,
        val hasResolveSilent: Boolean,
    )

    private val expectedEntries = listOf(
        ExpectedSendVariant(
            kind = BotSendVariantKind.SILENT,
            path = "/api/bot/sendMessageSilent",
            command = "sendMessageSilent",
            disabledError = "silent_send_disabled",
            missingRequiredError = "chatId/text required",
            fixedMessageType = null,
            responseKeys = listOf("ok", "messageId", "silent", "type"),
            hasResolveSilent = false,
        ),
        ExpectedSendVariant(
            kind = BotSendVariantKind.MARKDOWN,
            path = "/api/bot/sendMarkdown",
            command = "sendMarkdown",
            disabledError = "markdown disabled by admin",
            missingRequiredError = "chatId/text required",
            fixedMessageType = "MARKDOWN",
            responseKeys = listOf("ok", "messageId", "type", "silent"),
            hasResolveSilent = true,
        ),
        ExpectedSendVariant(
            kind = BotSendVariantKind.NUDGE,
            path = "/api/bot/sendNudge",
            command = "sendNudge",
            disabledError = "nudge_disabled",
            missingRequiredError = "chatId required",
            fixedMessageType = "NUDGE",
            responseKeys = listOf("ok", "messageId", "type"),
            hasResolveSilent = false,
        ),
    )

    @Test
    fun `table contains 3 unique send variant routes with api bot prefix`() {
        assertEquals(3, expectedEntries.size)
        assertEquals(3, BOT_SEND_VARIANT_TABLE.size)

        val paths = BOT_SEND_VARIANT_TABLE.map(BotSendVariantSpec::path)
        assertEquals(paths.size, paths.toSet().size, "duplicate paths in BOT_SEND_VARIANT_TABLE")

        val kinds = BOT_SEND_VARIANT_TABLE.map(BotSendVariantSpec::kind)
        assertEquals(kinds.size, kinds.toSet().size, "duplicate kinds in BOT_SEND_VARIANT_TABLE")

        BOT_SEND_VARIANT_TABLE.forEach { spec ->
            assertTrue(spec.path.startsWith("/api/bot/"), "expected /api/bot/ prefix for ${spec.path}")
            assertEquals("/api/bot/${spec.command}", spec.path, "path/command alignment mismatch for ${spec.path}")
        }
    }

    @Test
    fun `every spec matches exact contract for guard missing error message type and response key order`() {
        assertEquals(expectedEntries.size, BOT_SEND_VARIANT_TABLE.size)
        expectedEntries.zip(BOT_SEND_VARIANT_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.kind, actual.kind, "kind mismatch for ${expected.path}")
            assertEquals(expected.path, actual.path, "path mismatch")
            assertEquals(expected.command, actual.command, "command mismatch for ${expected.path}")
            assertNotNull(actual.guard.predicate as (() -> Boolean)?, "guard predicate must not be null for ${expected.path}")
            assertEquals(expected.disabledError, actual.guard.disabledError, "disabledError mismatch for ${expected.path}")
            assertEquals(
                expected.missingRequiredError,
                actual.missingRequiredError,
                "missingRequiredError mismatch for ${expected.path}",
            )
            assertEquals(expected.fixedMessageType, actual.fixedMessageType, "fixedMessageType mismatch for ${expected.path}")
            assertEquals(expected.responseKeys, actual.responseKeys, "responseKeys mismatch for ${expected.path}")
            assertEquals(
                expected.hasResolveSilent,
                actual.resolveSilent != null,
                "resolveSilent presence mismatch for ${expected.path}",
            )
        }
    }

    @Test
    fun `guards predicates commands and response key orders are pairwise distinct across all 3 endpoints`() {
        assertEquals(3, BOT_SEND_VARIANT_TABLE.map { it.guard.disabledError }.toSet().size)
        assertEquals(3, BOT_SEND_VARIANT_TABLE.map { it.guard.predicate }.toSet().size)
        assertEquals(3, BOT_SEND_VARIANT_TABLE.map { it.command }.toSet().size)
        assertEquals(3, BOT_SEND_VARIANT_TABLE.map { it.path }.toSet().size)
        assertEquals(3, BOT_SEND_VARIANT_TABLE.map { it.responseKeys }.toSet().size)
        // SILENT and MARKDOWN share "chatId/text required", NUDGE is distinct ("chatId required").
        assertEquals(
            setOf("chatId/text required", "chatId required"),
            BOT_SEND_VARIANT_TABLE.map { it.missingRequiredError }.toSet(),
        )
    }

    @Test
    fun `silent spec parses text and parseMode and builds exact ordered payload`() {
        val spec = BOT_SEND_VARIANT_TABLE.first { it.kind == BotSendVariantKind.SILENT }

        assertNull(spec.parse(buildJsonObject { put("chatId", "c1") }))
        assertNull(spec.parse(buildJsonObject { put("text", "hi") }))

        val textParsed = assertNotNull(spec.parse(buildJsonObject {
            put("chatId", "c1")
            put("text", "hello")
        }))
        assertEquals("c1", textParsed.chatId)
        assertEquals("hello", textParsed.content)
        assertEquals("TEXT", textParsed.messageType)

        val mdParsed = assertNotNull(spec.parse(buildJsonObject {
            put("chatId", "c1")
            put("text", "*bold*")
            put("parseMode", "md")
        }))
        assertEquals("MARKDOWN", mdParsed.messageType)

        val payload = spec.buildResponse("bot_123", mdParsed, false)
        assertEquals(spec.responseKeys, payload.keys.toList())
        assertEquals(true, (payload["ok"] as JsonPrimitive).booleanOrNull)
        assertEquals("bot_123", (payload["messageId"] as JsonPrimitive).contentOrNull)
        assertEquals(true, (payload["silent"] as JsonPrimitive).booleanOrNull)
        assertEquals("MARKDOWN", (payload["type"] as JsonPrimitive).contentOrNull)
    }

    @Test
    fun `markdown spec parses markdown alias and silentRequested and builds exact ordered payload`() {
        val spec = BOT_SEND_VARIANT_TABLE.first { it.kind == BotSendVariantKind.MARKDOWN }

        assertNull(spec.parse(buildJsonObject { put("chatId", "c1") }))
        assertNull(spec.parse(buildJsonObject { put("markdown", "# title") }))

        val parsed = assertNotNull(spec.parse(buildJsonObject {
            put("chatId", "c2")
            put("markdown", "# title")
            put("silent", true)
        }))
        assertEquals("c2", parsed.chatId)
        assertEquals("# title", parsed.content)
        assertEquals("MARKDOWN", parsed.messageType)
        assertTrue(parsed.silentRequested)

        val payloadTrue = spec.buildResponse("bot_456", parsed, true)
        assertEquals(spec.responseKeys, payloadTrue.keys.toList())
        assertEquals(true, (payloadTrue["ok"] as JsonPrimitive).booleanOrNull)
        assertEquals("bot_456", (payloadTrue["messageId"] as JsonPrimitive).contentOrNull)
        assertEquals("MARKDOWN", (payloadTrue["type"] as JsonPrimitive).contentOrNull)
        assertEquals(true, (payloadTrue["silent"] as JsonPrimitive).booleanOrNull)

        val payloadFalse = spec.buildResponse("bot_456", parsed, false)
        assertEquals(spec.responseKeys, payloadFalse.keys.toList())
        assertEquals(false, (payloadFalse["silent"] as JsonPrimitive).booleanOrNull)
    }

    @Test
    fun `nudge spec builds default and custom content and exact ordered payload`() {
        val spec = BOT_SEND_VARIANT_TABLE.first { it.kind == BotSendVariantKind.NUDGE }

        assertNull(spec.parse(buildJsonObject { put("text", "wake up") }))

        val defaultParsed = assertNotNull(spec.parse(buildJsonObject { put("chatId", "c3") }))
        assertEquals("c3", defaultParsed.chatId)
        assertEquals("👋 nudge", defaultParsed.content)
        assertEquals("NUDGE", defaultParsed.messageType)

        val customParsed = assertNotNull(spec.parse(buildJsonObject {
            put("chatId", "c3")
            put("text", "a".repeat(100))
        }))
        assertEquals("👋 " + "a".repeat(80), customParsed.content)
        assertEquals("NUDGE", customParsed.messageType)

        val payload = spec.buildResponse("bot_789", customParsed, false)
        assertEquals(spec.responseKeys, payload.keys.toList())
        assertEquals(true, (payload["ok"] as JsonPrimitive).booleanOrNull)
        assertEquals("bot_789", (payload["messageId"] as JsonPrimitive).contentOrNull)
        assertEquals("NUDGE", (payload["type"] as JsonPrimitive).contentOrNull)
    }
}
