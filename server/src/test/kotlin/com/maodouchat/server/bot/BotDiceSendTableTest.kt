package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_DICE_SEND_TABLE
import com.maodouchat.server.plugins.BotDiceSendFields
import com.maodouchat.server.plugins.BotDiceSendKind
import com.maodouchat.server.plugins.BotDiceSendSpec
import com.maodouchat.server.plugins.buildBotDiceSendResponse
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BotDiceSendTableTest {

    private data class ExpectedDiceSend(
        val path: String,
        val command: String,
        val kind: BotDiceSendKind,
        val guardBeforeParse: Boolean,
        val guardError: String,
        val missingRequiredError: String,
        val responseKeys: List<String>,
    )

    private val expectedEntries = listOf(
        ExpectedDiceSend(
            path = "/api/bot/sendDice",
            command = "sendDice",
            kind = BotDiceSendKind.DICE,
            guardBeforeParse = false,
            guardError = "group play disabled",
            missingRequiredError = "chatId required",
            responseKeys = listOf("ok", "messageId", "value", "sides"),
        ),
        ExpectedDiceSend(
            path = "/api/bot/sendDiceCustom",
            command = "sendDiceCustom",
            kind = BotDiceSendKind.DICE_CUSTOM,
            guardBeforeParse = true,
            guardError = "group_play_disabled",
            missingRequiredError = "chatId required",
            responseKeys = listOf("ok", "messageId", "sides", "value"),
        ),
    )

    @Test
    fun `table contains 2 unique dice send routes with api bot prefix`() {
        assertEquals(2, expectedEntries.size)
        assertEquals(2, BOT_DICE_SEND_TABLE.size)

        val paths = BOT_DICE_SEND_TABLE.map(BotDiceSendSpec::path)
        assertEquals(paths.size, paths.toSet().size, "duplicate paths in BOT_DICE_SEND_TABLE")

        val commands = BOT_DICE_SEND_TABLE.map(BotDiceSendSpec::command)
        assertEquals(commands.size, commands.toSet().size, "duplicate commands in BOT_DICE_SEND_TABLE")

        val kinds = BOT_DICE_SEND_TABLE.map(BotDiceSendSpec::kind)
        assertEquals(kinds.size, kinds.toSet().size, "duplicate kinds in BOT_DICE_SEND_TABLE")

        BOT_DICE_SEND_TABLE.forEach { spec ->
            assertTrue(spec.path.startsWith("/api/bot/"), "expected /api/bot/ prefix for ${spec.path}")
            assertEquals("/api/bot/${spec.command}", spec.path, "path/command alignment mismatch for ${spec.path}")
        }
    }

    @Test
    fun `every spec matches exact contract for path command kind guard error and response key order`() {
        assertEquals(expectedEntries.size, BOT_DICE_SEND_TABLE.size)
        expectedEntries.zip(BOT_DICE_SEND_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.path, actual.path, "path mismatch")
            assertEquals(expected.command, actual.command, "command mismatch for ${expected.path}")
            assertEquals(expected.kind, actual.kind, "kind mismatch for ${expected.path}")
            assertEquals(
                expected.guardBeforeParse,
                actual.guardBeforeParse,
                "guardBeforeParse mismatch for ${expected.path}",
            )
            assertEquals(expected.guardError, actual.guardError, "guardError mismatch for ${expected.path}")
            assertEquals(
                expected.missingRequiredError,
                actual.missingRequiredError,
                "missingRequiredError mismatch for ${expected.path}",
            )
            assertEquals(expected.responseKeys, actual.responseKeys, "responseKeys mismatch for ${expected.path}")
        }
    }

    @Test
    fun `dice and diceCustom differ on guard position guard error content format and response key order`() {
        val byKind = BOT_DICE_SEND_TABLE.associateBy(BotDiceSendSpec::kind)
        val dice = assertNotNull(byKind[BotDiceSendKind.DICE])
        val diceCustom = assertNotNull(byKind[BotDiceSendKind.DICE_CUSTOM])

        // 守卫位置不同：sendDice 在成员校验之后，sendDiceCustom 在 parse 之前。
        assertNotEquals(dice.guardBeforeParse, diceCustom.guardBeforeParse)
        assertFalse(dice.guardBeforeParse)
        assertTrue(diceCustom.guardBeforeParse)

        // 守卫文案不同：空格文案 vs 下划线文案。
        assertNotEquals(dice.guardError, diceCustom.guardError)
        assertEquals("group play disabled", dice.guardError)
        assertEquals("group_play_disabled", diceCustom.guardError)

        // 响应键序不同：value,sides vs sides,value。
        assertNotEquals(dice.responseKeys, diceCustom.responseKeys)
        assertEquals(listOf("ok", "messageId", "value", "sides"), dice.responseKeys)
        assertEquals(listOf("ok", "messageId", "sides", "value"), diceCustom.responseKeys)

        val dicePayload = buildBotDiceSendResponse(dice, messageId = "bot_1", value = 4, sides = 6)
        assertEquals(dice.responseKeys, dicePayload.keys.toList())
        assertEquals(true, (dicePayload["ok"] as JsonPrimitive).booleanOrNull)
        assertEquals("bot_1", (dicePayload["messageId"] as JsonPrimitive).contentOrNull)
        assertEquals(4, (dicePayload["value"] as JsonPrimitive).intOrNull)
        assertEquals(6, (dicePayload["sides"] as JsonPrimitive).intOrNull)

        val customPayload = buildBotDiceSendResponse(diceCustom, messageId = "bot_2", value = 7, sides = 20)
        assertEquals(diceCustom.responseKeys, customPayload.keys.toList())
        assertEquals(true, (customPayload["ok"] as JsonPrimitive).booleanOrNull)
        assertEquals("bot_2", (customPayload["messageId"] as JsonPrimitive).contentOrNull)
        assertEquals(20, (customPayload["sides"] as JsonPrimitive).intOrNull)
        assertEquals(7, (customPayload["value"] as JsonPrimitive).intOrNull)

        // 内容模板不同。
        val sample = BotDiceSendFields(chatId = "c1", diceEmoji = "🎯", sides = 10)
        assertEquals("🎯 3/10", dice.buildContent(sample, 3))
        assertEquals("🎲 3/10", dice.buildContent(sample.copy(diceEmoji = null), 3))
        assertEquals("DICE:10|3|bot dice roll", diceCustom.buildContent(sample, 3))
        assertNotEquals(dice.buildContent(sample, 3), diceCustom.buildContent(sample, 3))
    }

    @Test
    fun `dice spec parses chatId emoji sides with defaults clamping and rejects missing chatId`() {
        val spec = BOT_DICE_SEND_TABLE.first { it.kind == BotDiceSendKind.DICE }

        assertNull(spec.parse(buildJsonObject { }))
        assertNull(spec.parse(buildJsonObject { put("emoji", "🏀") }))
        assertNull(spec.parse(buildJsonObject { put("chatId", "   ") }))

        val defaultFields = assertNotNull(spec.parse(buildJsonObject { put("chatId", "c1") }))
        assertEquals("c1", defaultFields.chatId)
        assertNull(defaultFields.diceEmoji)
        assertEquals(6, defaultFields.sides)
        assertEquals("🎲 5/6", spec.buildContent(defaultFields, 5))

        val basketball = assertNotNull(
            spec.parse(
                buildJsonObject {
                    put("chatId", "c2")
                    put("emoji", "🏀")
                },
            ),
        )
        assertEquals("c2", basketball.chatId)
        assertEquals("🏀", basketball.diceEmoji)
        assertEquals(5, basketball.sides)

        val explicitOverride = assertNotNull(
            spec.parse(
                buildJsonObject {
                    put("chatId", "c3")
                    put("emoji", "🎰")
                    put("sides", "20")
                },
            ),
        )
        assertEquals("c3", explicitOverride.chatId)
        assertEquals("🎰", explicitOverride.diceEmoji)
        assertEquals(20, explicitOverride.sides)

        val fallbackOnInvalidSides = assertNotNull(
            spec.parse(
                buildJsonObject {
                    put("chatId", "c4")
                    put("emoji", "🎰")
                    put("sides", "abc")
                },
            ),
        )
        assertEquals(64, fallbackOnInvalidSides.sides)

        val clampedLow = assertNotNull(spec.parse(buildJsonObject { put("chatId", "c5"); put("sides", 1) }))
        assertEquals(2, clampedLow.sides)
        val clampedHigh = assertNotNull(spec.parse(buildJsonObject { put("chatId", "c6"); put("sides", 999) }))
        assertEquals(100, clampedHigh.sides)
    }

    @Test
    fun `diceCustom spec parses chatId sides ignores emoji and rejects missing chatId`() {
        val spec = BOT_DICE_SEND_TABLE.first { it.kind == BotDiceSendKind.DICE_CUSTOM }

        assertNull(spec.parse(buildJsonObject { }))
        assertNull(spec.parse(buildJsonObject { put("sides", 12) }))
        assertNull(spec.parse(buildJsonObject { put("chatId", "   ") }))

        val defaultFields = assertNotNull(
            spec.parse(
                buildJsonObject {
                    put("chatId", "c1")
                    put("emoji", "🎰")
                },
            ),
        )
        assertEquals("c1", defaultFields.chatId)
        assertNull(defaultFields.diceEmoji)
        assertEquals(6, defaultFields.sides)
        assertEquals("DICE:6|4|bot dice roll", spec.buildContent(defaultFields, 4))

        val explicitFields = assertNotNull(
            spec.parse(
                buildJsonObject {
                    put("chatId", "c2")
                    put("sides", 12)
                },
            ),
        )
        assertEquals("c2", explicitFields.chatId)
        assertNull(explicitFields.diceEmoji)
        assertEquals(12, explicitFields.sides)
        assertEquals("DICE:12|9|bot dice roll", spec.buildContent(explicitFields, 9))

        val invalidSides = assertNotNull(
            spec.parse(
                buildJsonObject {
                    put("chatId", "c3")
                    put("emoji", "🎰")
                    put("sides", "not-a-number")
                },
            ),
        )
        assertEquals(6, invalidSides.sides)

        val clampedLow = assertNotNull(spec.parse(buildJsonObject { put("chatId", "c4"); put("sides", 0) }))
        assertEquals(2, clampedLow.sides)
        val clampedHigh = assertNotNull(spec.parse(buildJsonObject { put("chatId", "c5"); put("sides", 500) }))
        assertEquals(100, clampedHigh.sides)
    }
}
