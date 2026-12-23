package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_USER_INTERACTION_TABLE
import com.maodouchat.server.plugins.bot.parse.BotChatCallbackFields
import com.maodouchat.server.plugins.bot.parse.BotChatCallbackFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotInboxFields
import com.maodouchat.server.plugins.BotUserInteractionGuard
import com.maodouchat.server.plugins.BotUserInteractionSpec
import com.maodouchat.server.plugins.bot.parse.parseBotChatCallbackFields
import com.maodouchat.server.plugins.bot.parse.parseBotInboxFields
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BotUserInteractionTableTest {

    private data class ExpectedUserInteraction(
        val path: String,
        val limiterKeyPrefix: String,
        val maxBodyBytes: Int,
        val extraGuards: List<BotUserInteractionGuard>,
    )

    private val expectedEntries = listOf(
        ExpectedUserInteraction(
            path = "/api/chats/{chatId}/bot-inbox",
            limiterKeyPrefix = "bot-inbox",
            maxBodyBytes = 8_192,
            extraGuards = listOf(
                BotUserInteractionGuard.MESSAGE_RESTRICTED,
                BotUserInteractionGuard.BOTS_ALLOWED,
            ),
        ),
        ExpectedUserInteraction(
            path = "/api/chats/{chatId}/bot-callback",
            limiterKeyPrefix = "bot-callback",
            maxBodyBytes = 16_384,
            extraGuards = emptyList(),
        ),
    )

    @Test
    fun `table contains 2 unique user interaction routes with chatId prefix`() {
        assertEquals(2, expectedEntries.size)
        assertEquals(2, BOT_USER_INTERACTION_TABLE.size)

        val paths = BOT_USER_INTERACTION_TABLE.map(BotUserInteractionSpec::path)
        assertEquals(paths.size, paths.toSet().size, "duplicate paths in BOT_USER_INTERACTION_TABLE")
        assertEquals(expectedEntries.map(ExpectedUserInteraction::path).toSet(), paths.toSet())

        val prefixes = BOT_USER_INTERACTION_TABLE.map(BotUserInteractionSpec::limiterKeyPrefix)
        assertEquals(prefixes.size, prefixes.toSet().size, "duplicate limiterKeyPrefix in BOT_USER_INTERACTION_TABLE")

        BOT_USER_INTERACTION_TABLE.forEach { spec ->
            assertTrue(
                spec.path.startsWith("/api/chats/{chatId}/"),
                "expected /api/chats/{chatId}/ prefix for ${spec.path}",
            )
            assertEquals(
                "/api/chats/{chatId}/${spec.limiterKeyPrefix}",
                spec.path,
                "path/limiterKeyPrefix alignment mismatch for ${spec.path}",
            )
            assertTrue(spec.maxBodyBytes > 0, "expected positive maxBodyBytes for ${spec.path}")
        }
    }

    @Test
    fun `every spec matches exact contract for path limiterKeyPrefix maxBodyBytes and extraGuards`() {
        assertEquals(expectedEntries.size, BOT_USER_INTERACTION_TABLE.size)
        expectedEntries.zip(BOT_USER_INTERACTION_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.path, actual.path, "path mismatch")
            assertEquals(
                expected.limiterKeyPrefix,
                actual.limiterKeyPrefix,
                "limiterKeyPrefix mismatch for ${expected.path}",
            )
            assertEquals(
                expected.maxBodyBytes,
                actual.maxBodyBytes,
                "maxBodyBytes mismatch for ${expected.path}",
            )
            assertEquals(
                expected.extraGuards,
                actual.extraGuards,
                "extraGuards mismatch for ${expected.path}",
            )
        }
    }

    @Test
    fun `inbox carries both extra guards in order while callback carries none`() {
        val byPath = BOT_USER_INTERACTION_TABLE.associateBy(BotUserInteractionSpec::path)
        val inbox = assertNotNull(byPath["/api/chats/{chatId}/bot-inbox"])
        val callback = assertNotNull(byPath["/api/chats/{chatId}/bot-callback"])

        assertEquals(2, inbox.extraGuards.size)
        assertEquals(
            listOf(
                BotUserInteractionGuard.MESSAGE_RESTRICTED,
                BotUserInteractionGuard.BOTS_ALLOWED,
            ),
            inbox.extraGuards,
        )
        assertEquals(0, callback.extraGuards.size)
        assertEquals(emptyList(), callback.extraGuards)
        assertNotEquals(inbox.extraGuards, callback.extraGuards)
        assertNotEquals(inbox.maxBodyBytes, callback.maxBodyBytes)
        assertNotEquals(inbox.limiterKeyPrefix, callback.limiterKeyPrefix)
    }

    @Test
    fun `spec init rejects invalid path prefix blank limiterKeyPrefix or non-positive maxBodyBytes`() {
        assertFailsWith<IllegalArgumentException> {
            BotUserInteractionSpec(
                path = "/api/bot/bot-inbox",
                limiterKeyPrefix = "bot-inbox",
                maxBodyBytes = 8_192,
                execute = {},
            )
        }
        assertFailsWith<IllegalArgumentException> {
            BotUserInteractionSpec(
                path = "/api/chats/{chatId}/bot-inbox",
                limiterKeyPrefix = "   ",
                maxBodyBytes = 8_192,
                execute = {},
            )
        }
        assertFailsWith<IllegalArgumentException> {
            BotUserInteractionSpec(
                path = "/api/chats/{chatId}/bot-inbox",
                limiterKeyPrefix = "bot-inbox",
                maxBodyBytes = 0,
                execute = {},
            )
        }
        assertFailsWith<IllegalArgumentException> {
            BotUserInteractionSpec(
                path = "/api/chats/{chatId}/bot-callback",
                limiterKeyPrefix = "bot-callback",
                maxBodyBytes = -1,
                execute = {},
            )
        }
    }

    @Test
    fun `parseBotInboxFields and parseBotChatCallbackFields preserve exact contract`() {
        assertEquals(
            BotInboxFields(text = "/help", botIdHint = "bot_1"),
            parseBotInboxFields(buildJsonObject { put("text", "/help"); put("botId", "bot_1") }),
        )
        assertEquals(
            BotInboxFields(text = "", botIdHint = null),
            parseBotInboxFields(buildJsonObject { put("text", buildJsonArray {}); put("botId", "   ") }),
        )

        val validCallback = assertIs<BotChatCallbackFieldsResult.Ok>(
            parseBotChatCallbackFields(
                buildJsonObject {
                    put("messageId", "msg_1")
                    put("botUserId", "bot_u_1")
                    put("callbackData", "ok:1")
                },
            ),
        )
        assertEquals(
            BotChatCallbackFields(messageId = "msg_1", botUserId = "bot_u_1", callbackData = "ok:1"),
            validCallback.fields,
        )
        assertIs<BotChatCallbackFieldsResult.Invalid>(parseBotChatCallbackFields(buildJsonObject {}))
        assertIs<BotChatCallbackFieldsResult.Invalid>(
            parseBotChatCallbackFields(
                buildJsonObject {
                    put("messageId", "m".repeat(81))
                    put("botUserId", "bot_u_1")
                    put("callbackData", "ok")
                },
            ),
        )
        // 显式 JsonNull 透传为字面量 "null"
        val nullCallback = assertIs<BotChatCallbackFieldsResult.Ok>(
            parseBotChatCallbackFields(
                buildJsonObject {
                    put("messageId", JsonNull)
                    put("botUserId", "bot_u_1")
                    put("callbackData", "ok")
                },
            ),
        )
        assertEquals("null", nullCallback.fields.messageId)
    }
}
