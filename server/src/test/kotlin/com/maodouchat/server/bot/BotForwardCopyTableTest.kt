package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_FORWARD_COPY_TABLE
import com.maodouchat.server.plugins.bot.parse.BotForwardCopyFields
import com.maodouchat.server.plugins.bot.parse.BotForwardCopyFieldsResult
import com.maodouchat.server.plugins.BotForwardCopySpec
import com.maodouchat.server.plugins.bot.parse.parseBotForwardCopyFields
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BotForwardCopyTableTest {

    private data class ExpectedForwardCopy(
        val path: String,
        val command: String,
        val unsupportedTypeError: String,
        val encryptedContentError: String,
        val publishFailedError: String,
        val stripInlineMeta: Boolean,
        val appendForwardedFrom: Boolean,
    )

    private val expectedEntries = listOf(
        ExpectedForwardCopy(
            path = "/api/bot/copyMessage",
            command = "copyMessage",
            unsupportedTypeError = "only TEXT/MARKDOWN copy supported for bots",
            encryptedContentError = "cannot copy encrypted content",
            publishFailedError = "copy failed",
            stripInlineMeta = true,
            appendForwardedFrom = false,
        ),
        ExpectedForwardCopy(
            path = "/api/bot/forwardMessage",
            command = "forwardMessage",
            unsupportedTypeError = "only TEXT/MARKDOWN forward supported for bots",
            encryptedContentError = "cannot forward encrypted content",
            publishFailedError = "forward failed",
            stripInlineMeta = false,
            appendForwardedFrom = true,
        ),
    )

    @Test
    fun `table contains 2 unique forward and copy routes with api bot prefix`() {
        assertEquals(2, expectedEntries.size)
        assertEquals(2, BOT_FORWARD_COPY_TABLE.size)

        val paths = BOT_FORWARD_COPY_TABLE.map(BotForwardCopySpec::path)
        assertEquals(paths.size, paths.toSet().size, "duplicate paths in BOT_FORWARD_COPY_TABLE")
        assertEquals(expectedEntries.map(ExpectedForwardCopy::path).toSet(), paths.toSet())

        val commands = BOT_FORWARD_COPY_TABLE.map(BotForwardCopySpec::command)
        assertEquals(commands.size, commands.toSet().size, "duplicate commands in BOT_FORWARD_COPY_TABLE")

        BOT_FORWARD_COPY_TABLE.forEach { spec ->
            assertTrue(spec.path.startsWith("/api/bot/"), "expected /api/bot/ prefix for ${spec.path}")
            assertEquals("/api/bot/${spec.command}", spec.path, "path/command alignment mismatch for ${spec.path}")
        }
    }

    @Test
    fun `every spec matches exact contract for path command errors and flags`() {
        assertEquals(expectedEntries.size, BOT_FORWARD_COPY_TABLE.size)
        expectedEntries.zip(BOT_FORWARD_COPY_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.path, actual.path, "path mismatch")
            assertEquals(expected.command, actual.command, "command mismatch for ${expected.path}")
            assertEquals(
                expected.unsupportedTypeError,
                actual.unsupportedTypeError,
                "unsupportedTypeError mismatch for ${expected.path}",
            )
            assertEquals(
                expected.encryptedContentError,
                actual.encryptedContentError,
                "encryptedContentError mismatch for ${expected.path}",
            )
            assertEquals(
                expected.publishFailedError,
                actual.publishFailedError,
                "publishFailedError mismatch for ${expected.path}",
            )
            assertEquals(
                expected.stripInlineMeta,
                actual.stripInlineMeta,
                "stripInlineMeta mismatch for ${expected.path}",
            )
            assertEquals(
                expected.appendForwardedFrom,
                actual.appendForwardedFrom,
                "appendForwardedFrom mismatch for ${expected.path}",
            )
        }
    }

    @Test
    fun `copy and forward specs differ on command and errors with mirrored flags`() {
        val byPath = BOT_FORWARD_COPY_TABLE.associateBy(BotForwardCopySpec::path)
        val copy = assertNotNull(byPath["/api/bot/copyMessage"])
        val forward = assertNotNull(byPath["/api/bot/forwardMessage"])

        assertNotEquals(copy.command, forward.command, "command must differ between copy and forward")
        assertNotEquals(
            copy.unsupportedTypeError,
            forward.unsupportedTypeError,
            "unsupportedTypeError must differ between copy and forward",
        )
        assertNotEquals(
            copy.encryptedContentError,
            forward.encryptedContentError,
            "encryptedContentError must differ between copy and forward",
        )
        assertNotEquals(
            copy.publishFailedError,
            forward.publishFailedError,
            "publishFailedError must differ between copy and forward",
        )

        assertTrue(copy.stripInlineMeta)
        assertFalse(copy.appendForwardedFrom)
        assertFalse(forward.stripInlineMeta)
        assertTrue(forward.appendForwardedFrom)
        assertEquals(!copy.stripInlineMeta, forward.stripInlineMeta)
        assertEquals(!copy.appendForwardedFrom, forward.appendForwardedFrom)
        assertEquals(!copy.stripInlineMeta, copy.appendForwardedFrom)
        assertEquals(!forward.stripInlineMeta, forward.appendForwardedFrom)
    }

    @Test
    fun `parseBotForwardCopyFields rejects missing or blank fields and parses valid inputs`() {
        assertEquals(BotForwardCopyFieldsResult.MissingRequired, parseBotForwardCopyFields(buildJsonObject {}))
        assertEquals(
            BotForwardCopyFieldsResult.MissingRequired,
            parseBotForwardCopyFields(buildJsonObject { put("fromChatId", "c1"); put("chatId", "c2") }),
        )
        assertEquals(
            BotForwardCopyFieldsResult.MissingRequired,
            parseBotForwardCopyFields(buildJsonObject { put("fromChatId", "c1"); put("messageId", "m1") }),
        )
        assertEquals(
            BotForwardCopyFieldsResult.MissingRequired,
            parseBotForwardCopyFields(buildJsonObject { put("chatId", "c2"); put("messageId", "m1") }),
        )
        assertEquals(
            BotForwardCopyFieldsResult.MissingRequired,
            parseBotForwardCopyFields(
                buildJsonObject { put("fromChatId", "  "); put("chatId", "c2"); put("messageId", "m1") },
            ),
        )
        assertEquals(
            BotForwardCopyFieldsResult.MissingRequired,
            parseBotForwardCopyFields(
                buildJsonObject { put("fromChatId", "c1"); put("chatId", ""); put("messageId", "m1") },
            ),
        )
        assertEquals(
            BotForwardCopyFieldsResult.MissingRequired,
            parseBotForwardCopyFields(
                buildJsonObject { put("fromChatId", "c1"); put("chatId", "c2"); put("messageId", "\t\n") },
            ),
        )

        assertEquals(
            BotForwardCopyFieldsResult.Ok(BotForwardCopyFields("c1", "c2", "m1")),
            parseBotForwardCopyFields(
                buildJsonObject { put("fromChatId", "c1"); put("chatId", "c2"); put("messageId", "m1") },
            ),
        )
        // snake_case 与 toChatId 别名支持，且主字段存在时（含显式 JsonNull）不穿透别名。
        assertEquals(
            BotForwardCopyFieldsResult.Ok(BotForwardCopyFields("c1", "c2", "m1")),
            parseBotForwardCopyFields(
                buildJsonObject { put("from_chat_id", "c1"); put("to_chat_id", "c2"); put("message_id", "m1") },
            ),
        )
        assertEquals(
            BotForwardCopyFieldsResult.Ok(BotForwardCopyFields("c1", "c_to", "m1")),
            parseBotForwardCopyFields(
                buildJsonObject { put("fromChatId", "c1"); put("toChatId", "c_to"); put("messageId", "m1") },
            ),
        )
        assertEquals(
            BotForwardCopyFieldsResult.Ok(BotForwardCopyFields("null", "c2", "m1")),
            parseBotForwardCopyFields(
                buildJsonObject {
                    put("fromChatId", JsonNull)
                    put("from_chat_id", "ignored")
                    put("chatId", "c2")
                    put("messageId", "m1")
                },
            ),
        )
    }
}
