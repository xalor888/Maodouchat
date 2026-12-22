package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_PIN_TABLE
import com.maodouchat.server.plugins.BotPinFields
import com.maodouchat.server.plugins.BotPinSpec
import com.maodouchat.server.plugins.resolvePinToggleState
import com.maodouchat.server.repository.PinResult
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BotPinTableTest {

    private data class ExpectedPinSpec(
        val path: String,
        val command: String,
        val missingRequiredError: String,
        val guardDisabledError: String?,
    )

    private val expectedEntries = listOf(
        ExpectedPinSpec(
            path = "/api/bot/pinChatMessage",
            command = "pinChatMessage",
            missingRequiredError = "chatId/messageId required",
            guardDisabledError = "message_pin_disabled",
        ),
        ExpectedPinSpec(
            path = "/api/bot/unpinChatMessage",
            command = "unpinChatMessage",
            missingRequiredError = "chatId/messageId required",
            guardDisabledError = null,
        ),
        ExpectedPinSpec(
            path = "/api/bot/unpinAllChatMessages",
            command = "unpinAllChatMessages",
            missingRequiredError = "chatId required",
            guardDisabledError = null,
        ),
    )

    @Test
    fun `table contains 3 unique pin routes with distinct commands and api bot prefix`() {
        assertEquals(3, expectedEntries.size)
        assertEquals(3, BOT_PIN_TABLE.size)

        val paths = BOT_PIN_TABLE.map(BotPinSpec::path)
        assertEquals(paths.size, paths.toSet().size, "duplicate paths in BOT_PIN_TABLE")
        assertEquals(expectedEntries.map(ExpectedPinSpec::path).toSet(), paths.toSet())

        val commands = BOT_PIN_TABLE.map(BotPinSpec::command)
        assertEquals(commands.size, commands.toSet().size, "duplicate commands in BOT_PIN_TABLE")

        BOT_PIN_TABLE.forEach { spec ->
            assertTrue(spec.path.startsWith("/api/bot/"), "expected /api/bot/ prefix for ${spec.path}")
            assertEquals("/api/bot/${spec.command}", spec.path, "path/command alignment mismatch for ${spec.path}")
        }
    }

    @Test
    fun `every spec matches exact contract for path command missingRequiredError and guard`() {
        assertEquals(expectedEntries.size, BOT_PIN_TABLE.size)
        expectedEntries.zip(BOT_PIN_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.path, actual.path, "path mismatch")
            assertEquals(expected.command, actual.command, "command mismatch for ${expected.path}")
            assertEquals(
                expected.missingRequiredError,
                actual.missingRequiredError,
                "missingRequiredError mismatch for ${expected.path}",
            )
            assertEquals(
                expected.guardDisabledError,
                actual.guard?.disabledError,
                "guard disabledError mismatch for ${expected.path}",
            )
        }

        val guarded = BOT_PIN_TABLE.filter { it.guard != null }
        assertEquals(listOf("/api/bot/pinChatMessage"), guarded.map(BotPinSpec::path))
    }

    @Test
    fun `pin and unpin parse require both chatId and messageId while unpinAll requires only chatId`() {
        val byPath = BOT_PIN_TABLE.associateBy(BotPinSpec::path)
        val pin = assertNotNull(byPath["/api/bot/pinChatMessage"])
        val unpin = assertNotNull(byPath["/api/bot/unpinChatMessage"])
        val unpinAll = assertNotNull(byPath["/api/bot/unpinAllChatMessages"])

        listOf(pin, unpin).forEach { spec ->
            assertNull(spec.parse(buildJsonObject {}), "empty object must be rejected for ${spec.path}")
            assertNull(
                spec.parse(buildJsonObject { put("chatId", "chat_1") }),
                "missing messageId must be rejected for ${spec.path}",
            )
            assertNull(
                spec.parse(buildJsonObject { put("messageId", "msg_1") }),
                "missing chatId must be rejected for ${spec.path}",
            )
            assertNull(
                spec.parse(buildJsonObject { put("chatId", ""); put("messageId", "msg_1") }),
                "empty chatId must be rejected for ${spec.path}",
            )
            assertNull(
                spec.parse(buildJsonObject { put("chatId", "chat_1"); put("messageId", "") }),
                "empty messageId must be rejected for ${spec.path}",
            )
            assertNull(
                spec.parse(buildJsonObject { put("chatId", "   "); put("messageId", "msg_1") }),
                "blank chatId must be rejected for ${spec.path}",
            )
            assertNull(
                spec.parse(buildJsonObject { put("chatId", "chat_1"); put("messageId", "\t\n") }),
                "blank messageId must be rejected for ${spec.path}",
            )
            assertEquals(
                BotPinFields(chatId = "chat_1", messageId = "msg_1"),
                spec.parse(buildJsonObject { put("chatId", "chat_1"); put("messageId", "msg_1") }),
                "valid payload mismatch for ${spec.path}",
            )
            // 与原 parse 一致：无 trim，显式 JsonNull 按字面量 "null" 透传。
            assertEquals(
                BotPinFields(chatId = " chat_1 ", messageId = " msg_1 "),
                spec.parse(buildJsonObject { put("chatId", " chat_1 "); put("messageId", " msg_1 ") }),
                "no-trim behavior mismatch for ${spec.path}",
            )
            assertEquals(
                BotPinFields(chatId = "null", messageId = "msg_1"),
                spec.parse(buildJsonObject { put("chatId", JsonNull); put("messageId", "msg_1") }),
                "explicit JsonNull behavior mismatch for ${spec.path}",
            )
        }

        // unpinAllChatMessages: 仅要求 chatId，messageId 恒为 null，无 trim，JsonNull -> "null"。
        assertNull(unpinAll.parse(buildJsonObject {}), "empty object must be rejected for unpinAll")
        assertNull(unpinAll.parse(buildJsonObject { put("chatId", "") }), "empty chatId must be rejected for unpinAll")
        assertNull(unpinAll.parse(buildJsonObject { put("chatId", "   ") }), "blank chatId must be rejected for unpinAll")
        assertEquals(
            BotPinFields(chatId = "chat_1", messageId = null),
            unpinAll.parse(buildJsonObject { put("chatId", "chat_1") }),
        )
        assertEquals(
            BotPinFields(chatId = "chat_1", messageId = null),
            unpinAll.parse(buildJsonObject { put("chatId", "chat_1"); put("messageId", "ignored_msg") }),
        )
        assertEquals(
            BotPinFields(chatId = " chat_1 ", messageId = null),
            unpinAll.parse(buildJsonObject { put("chatId", " chat_1 ") }),
        )
        assertEquals(
            BotPinFields(chatId = "null", messageId = null),
            unpinAll.parse(buildJsonObject { put("chatId", JsonNull) }),
        )
    }

    @Test
    fun `resolvePinToggleState returns true only for PINNED`() {
        assertTrue(resolvePinToggleState(PinResult.PINNED))
        PinResult.entries
            .filter { it != PinResult.PINNED }
            .forEach { result ->
                assertFalse(resolvePinToggleState(result), "expected false for $result")
            }
    }
}
