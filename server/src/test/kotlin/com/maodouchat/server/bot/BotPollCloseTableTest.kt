package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_POLL_CLOSE_TABLE
import com.maodouchat.server.plugins.bot.parse.BotClosePollFields
import com.maodouchat.server.plugins.bot.parse.BotClosePollFieldsResult
import com.maodouchat.server.plugins.BotPollCloseSpec
import com.maodouchat.server.plugins.bot.parse.BotStopPollFields
import com.maodouchat.server.plugins.bot.parse.BotStopPollFieldsResult
import com.maodouchat.server.plugins.bot.parse.parseBotClosePollFields
import com.maodouchat.server.plugins.bot.parse.parseBotStopPollFields
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BotPollCloseTableTest {

    private data class ExpectedPollClose(
        val path: String,
        val command: String,
        val failureError: String,
        val includeAlias: Boolean,
    )

    private val expectedEntries = listOf(
        ExpectedPollClose(
            path = "/api/bot/closePoll",
            command = "closePoll",
            failureError = "close failed (creator only)",
            includeAlias = false,
        ),
        ExpectedPollClose(
            path = "/api/bot/stopPoll",
            command = "stopPoll",
            failureError = "stop failed (creator only)",
            includeAlias = true,
        ),
    )

    @Test
    fun `table contains 2 unique poll close routes with api bot prefix`() {
        assertEquals(2, expectedEntries.size)
        assertEquals(2, BOT_POLL_CLOSE_TABLE.size)

        val paths = BOT_POLL_CLOSE_TABLE.map(BotPollCloseSpec::path)
        assertEquals(paths.size, paths.toSet().size, "duplicate paths in BOT_POLL_CLOSE_TABLE")
        assertEquals(expectedEntries.map(ExpectedPollClose::path).toSet(), paths.toSet())

        val commands = BOT_POLL_CLOSE_TABLE.map(BotPollCloseSpec::command)
        assertEquals(commands.size, commands.toSet().size, "duplicate commands in BOT_POLL_CLOSE_TABLE")

        BOT_POLL_CLOSE_TABLE.forEach { spec ->
            assertTrue(spec.path.startsWith("/api/bot/"), "expected /api/bot/ prefix for ${spec.path}")
            assertEquals("/api/bot/${spec.command}", spec.path, "path/command alignment mismatch for ${spec.path}")
        }
    }

    @Test
    fun `every spec matches exact contract for path command failureError and includeAlias`() {
        assertEquals(expectedEntries.size, BOT_POLL_CLOSE_TABLE.size)
        expectedEntries.zip(BOT_POLL_CLOSE_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.path, actual.path, "path mismatch")
            assertEquals(expected.command, actual.command, "command mismatch for ${expected.path}")
            assertEquals(expected.failureError, actual.failureError, "failureError mismatch for ${expected.path}")
            assertEquals(expected.includeAlias, actual.includeAlias, "includeAlias mismatch for ${expected.path}")
        }
    }

    @Test
    fun `close and stop specs differ on command failureError and includeAlias`() {
        val byPath = BOT_POLL_CLOSE_TABLE.associateBy(BotPollCloseSpec::path)
        val close = assertNotNull(byPath["/api/bot/closePoll"])
        val stop = assertNotNull(byPath["/api/bot/stopPoll"])

        assertNotEquals(close.command, stop.command, "command must differ between closePoll and stopPoll")
        assertNotEquals(
            close.failureError,
            stop.failureError,
            "failureError must differ between closePoll and stopPoll",
        )
        assertNotEquals(close.includeAlias, stop.includeAlias, "includeAlias must be false for closePoll and true for stopPoll")
        assertFalse(close.includeAlias, "closePoll must not emit alias field")
        assertTrue(stop.includeAlias, "stopPoll must emit alias field")
    }

    @Test
    fun `both close and stop parsers reject missing empty or blank pollId and return Ok for valid input`() {
        val invalidPayloads = listOf(
            buildJsonObject {},
            buildJsonObject { put("other", "poll_1") },
            buildJsonObject { put("pollId", "") },
            buildJsonObject { put("pollId", "   \t\n") },
        )

        invalidPayloads.forEach { payload ->
            assertIs<BotClosePollFieldsResult.Invalid>(
                parseBotClosePollFields(payload),
                "closePoll parse must reject $payload",
            )
            assertIs<BotStopPollFieldsResult.Invalid>(
                parseBotStopPollFields(payload),
                "stopPoll parse must reject $payload",
            )
        }

        // 正常 pollId -> Ok
        assertEquals(
            BotClosePollFieldsResult.Ok(BotClosePollFields("poll_1")),
            parseBotClosePollFields(buildJsonObject { put("pollId", "poll_1") }),
        )
        assertEquals(
            BotStopPollFieldsResult.Ok(BotStopPollFields("poll_1")),
            parseBotStopPollFields(buildJsonObject { put("pollId", "poll_1") }),
        )

        // 与原 parse 一致：无 trim，显式 JSON null 按字面量 "null" 透传。
        assertEquals(
            BotClosePollFieldsResult.Ok(BotClosePollFields(" poll_1 ")),
            parseBotClosePollFields(buildJsonObject { put("pollId", " poll_1 ") }),
        )
        assertEquals(
            BotStopPollFieldsResult.Ok(BotStopPollFields(" poll_1 ")),
            parseBotStopPollFields(buildJsonObject { put("pollId", " poll_1 ") }),
        )
        assertEquals(
            BotClosePollFieldsResult.Ok(BotClosePollFields("null")),
            parseBotClosePollFields(buildJsonObject { put("pollId", JsonNull) }),
        )
        assertEquals(
            BotStopPollFieldsResult.Ok(BotStopPollFields("null")),
            parseBotStopPollFields(buildJsonObject { put("pollId", JsonNull) }),
        )
    }
}
