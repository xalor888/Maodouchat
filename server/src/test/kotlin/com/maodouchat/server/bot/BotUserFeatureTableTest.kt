package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_USER_FEATURE_TABLE
import com.maodouchat.server.plugins.BotUserFeaturePathParam
import com.maodouchat.server.plugins.BotUserFeatureRateLimitSpec
import com.maodouchat.server.plugins.BotUserFeatureSpec
import com.maodouchat.server.plugins.OptionalBotStringResult
import com.maodouchat.server.plugins.parseOptionalBotStringField
import com.maodouchat.server.plugins.parseOptionalWebAppChatId
import com.maodouchat.server.plugins.validateBotUserFeatureSpecs
import io.ktor.http.HttpMethod
import java.io.File
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class BotUserFeatureTableTest {

    private data class ExpectedUserFeatureSpec(
        val method: HttpMethod,
        val path: String,
        val command: String,
        val primaryPathParam: BotUserFeaturePathParam,
        val secondaryPathParam: BotUserFeaturePathParam?,
        val requireParticipantBeforeRateLimit: Boolean,
        val rateLimit: BotUserFeatureRateLimitSpec?,
        val requireJsonBodyMaxBytes: Int?,
    )

    private val expectedSpecs = listOf(
        ExpectedUserFeatureSpec(
            method = HttpMethod.Post,
            path = "/api/chats/{chatId}/inline-query",
            command = "startInlineQuery",
            primaryPathParam = BotUserFeaturePathParam("chatId", "缺少聊天 ID"),
            secondaryPathParam = null,
            requireParticipantBeforeRateLimit = true,
            rateLimit = BotUserFeatureRateLimitSpec(keyPrefix = "inline-query"),
            requireJsonBodyMaxBytes = 16_384,
        ),
        ExpectedUserFeatureSpec(
            method = HttpMethod.Get,
            path = "/api/chats/{chatId}/inline-query/{inlineQueryId}",
            command = "getInlineQueryResult",
            primaryPathParam = BotUserFeaturePathParam("chatId", "缺少聊天 ID"),
            secondaryPathParam = BotUserFeaturePathParam("inlineQueryId", "缺少查询 ID"),
            requireParticipantBeforeRateLimit = false,
            rateLimit = null,
            requireJsonBodyMaxBytes = null,
        ),
        ExpectedUserFeatureSpec(
            method = HttpMethod.Post,
            path = "/api/bots/{botId}/webapp-session",
            command = "issueWebAppSession",
            primaryPathParam = BotUserFeaturePathParam("botId", "缺少 Bot ID"),
            secondaryPathParam = null,
            requireParticipantBeforeRateLimit = false,
            rateLimit = BotUserFeatureRateLimitSpec(keyPrefix = "webapp-session"),
            requireJsonBodyMaxBytes = null,
        ),
    )

    private fun locatePluginsRoot(): File {
        return listOf(
            File("src/main/kotlin/com/maodouchat/server/plugins"),
            File("server/src/main/kotlin/com/maodouchat/server/plugins"),
        ).firstOrNull(File::isDirectory)
            ?: error("cannot locate plugins root from ${File(".").absolutePath}")
    }

    @Test
    fun `table matches exact contract for all 3 lite-compatible user bot routes`() {
        assertEquals(3, expectedSpecs.size)
        assertEquals(3, BOT_USER_FEATURE_TABLE.size)

        val endpoints = BOT_USER_FEATURE_TABLE.map { it.method to it.path }
        assertEquals(endpoints.size, endpoints.toSet().size)
        val commands = BOT_USER_FEATURE_TABLE.map(BotUserFeatureSpec::command)
        assertEquals(commands.size, commands.toSet().size)

        expectedSpecs.zip(BOT_USER_FEATURE_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.method, actual.method, expected.command)
            assertEquals(expected.path, actual.path, expected.command)
            assertEquals(expected.command, actual.command, expected.path)
            assertEquals(expected.primaryPathParam, actual.primaryPathParam, expected.command)
            assertEquals(expected.secondaryPathParam, actual.secondaryPathParam, expected.command)
            assertEquals(
                expected.requireParticipantBeforeRateLimit,
                actual.requireParticipantBeforeRateLimit,
                expected.command,
            )
            assertEquals(expected.rateLimit, actual.rateLimit, expected.command)
            assertEquals(expected.requireJsonBodyMaxBytes, actual.requireJsonBodyMaxBytes, expected.command)
        }
    }

    @Test
    fun `spec init and validator reject invalid definitions and duplicates`() {
        assertFailsWith<IllegalArgumentException> {
            BotUserFeatureSpec(
                method = HttpMethod.Delete,
                path = "/api/bots/{botId}/webapp-session",
                command = "badMethod",
                primaryPathParam = BotUserFeaturePathParam("botId", "missing"),
                execute = {},
            )
        }
        assertFailsWith<IllegalArgumentException> {
            BotUserFeatureSpec(
                method = HttpMethod.Post,
                path = "/api/bot/webapp-session",
                command = "badPrefix",
                primaryPathParam = BotUserFeaturePathParam("botId", "missing"),
                execute = {},
            )
        }
        assertFailsWith<IllegalArgumentException> {
            BotUserFeatureSpec(
                method = HttpMethod.Post,
                path = "/api/bots/{botId}/webapp-session",
                command = "   ",
                primaryPathParam = BotUserFeaturePathParam("botId", "missing"),
                execute = {},
            )
        }
        assertFailsWith<IllegalArgumentException> {
            BotUserFeatureSpec(
                method = HttpMethod.Post,
                path = "/api/bots/{botId}/webapp-session",
                command = "badParticipantGuard",
                primaryPathParam = BotUserFeaturePathParam("botId", "missing"),
                requireParticipantBeforeRateLimit = true,
                execute = {},
            )
        }
        assertFailsWith<IllegalArgumentException> {
            BotUserFeatureSpec(
                method = HttpMethod.Post,
                path = "/api/bots/{botId}/webapp-session",
                command = "badBodyLimit",
                primaryPathParam = BotUserFeaturePathParam("botId", "missing"),
                requireJsonBodyMaxBytes = 0,
                execute = {},
            )
        }
        assertFailsWith<IllegalArgumentException> {
            BotUserFeatureRateLimitSpec(keyPrefix = "webapp-session", maxPerMinute = 0)
        }
        assertFailsWith<IllegalArgumentException> {
            validateBotUserFeatureSpecs(listOf(BOT_USER_FEATURE_TABLE.first(), BOT_USER_FEATURE_TABLE.first()))
        }
        val dupCommand = BOT_USER_FEATURE_TABLE.first().copy(path = "/api/bots/{botId}/other")
        assertFailsWith<IllegalArgumentException> {
            validateBotUserFeatureSpecs(listOf(BOT_USER_FEATURE_TABLE.first(), dupCommand))
        }
    }

    @Test
    fun `optional string and webapp chatId parsers preserve exact validation errors`() {
        assertEquals(
            OptionalBotStringResult.Ok(""),
            parseOptionalBotStringField(buildJsonObject {}, "query", "invalid query", 4, "query too long"),
        )
        assertEquals(
            OptionalBotStringResult.Ok(""),
            parseOptionalBotStringField(
                buildJsonObject { put("query", JsonNull) },
                "query",
                "invalid query",
                4,
                "query too long",
            ),
        )
        assertEquals(
            OptionalBotStringResult.Ok("abcd"),
            parseOptionalBotStringField(
                buildJsonObject { put("query", "abcd") },
                "query",
                "invalid query",
                4,
                "query too long",
            ),
        )
        assertEquals(
            OptionalBotStringResult.Invalid("invalid query"),
            parseOptionalBotStringField(
                buildJsonObject { put("query", 123) },
                "query",
                "invalid query",
                4,
                "query too long",
            ),
        )
        assertEquals(
            OptionalBotStringResult.Invalid("query too long"),
            parseOptionalBotStringField(
                buildJsonObject { put("query", "abcde") },
                "query",
                "invalid query",
                4,
                "query too long",
            ),
        )

        assertEquals(OptionalBotStringResult.Ok(null), parseOptionalWebAppChatId(buildJsonObject {}))
        assertEquals(
            OptionalBotStringResult.Ok(null),
            parseOptionalWebAppChatId(buildJsonObject { put("chatId", JsonNull) }),
        )
        assertEquals(
            OptionalBotStringResult.Ok("c_1"),
            parseOptionalWebAppChatId(buildJsonObject { put("chatId", "  c_1  ") }),
        )
        assertIs<OptionalBotStringResult.Invalid>(
            parseOptionalWebAppChatId(buildJsonObject { put("chatId", "   ") }),
        ).let { assertEquals("invalid chatId", it.error) }
        assertIs<OptionalBotStringResult.Invalid>(
            parseOptionalWebAppChatId(buildJsonObject { put("chatId", 42) }),
        ).let { assertEquals("invalid chatId", it.error) }
    }

    @Test
    fun `consolidated route files are removed and Routing wires auth-jwt wrapped table`() {
        val root = locatePluginsRoot()
        assertFalse(File(root, "bot/routes/BotInlineQueryRoutes.kt").exists())
        assertFalse(File(root, "bot/routes/BotWebAppSessionRoutes.kt").exists())
        val tableFile = File(root, "bot/table/BotUserFeatureTable.kt")
        assertTrue(tableFile.isFile)
        assertTrue("authenticate(\"auth-jwt\")" in tableFile.readText())

        val routing = File(root, "Routing.kt").readText()
        assertTrue("configureBotUserFeatureTableRoutes(" in routing)
        assertTrue("specs = BOT_USER_FEATURE_TABLE" in routing)
        assertFalse("configureBotInlineQueryRoutes(" in routing)
        assertFalse("configureBotWebAppSessionRoutes(" in routing)
    }
}
