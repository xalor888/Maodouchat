package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_JSON_ACTION_TABLE
import com.maodouchat.server.plugins.BotInlineQueryRegistry
import com.maodouchat.server.plugins.BotJsonActionFields
import com.maodouchat.server.plugins.BotJsonActionParseResult
import com.maodouchat.server.plugins.BotJsonActionSpec
import com.maodouchat.server.plugins.BoundedRateLimiter
import com.maodouchat.server.plugins.configureBotJsonActionTableRoutes
import com.maodouchat.server.plugins.validateBotJsonActionSpecs
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BotJsonActionTableTest {

    private data class ExpectedSpec(
        val path: String,
        val command: String,
        val maxBodyBytes: Int?,
        val requiresLeaveDeps: Boolean,
    )

    private val expectedSpecs = listOf(
        ExpectedSpec("/api/bot/answerCallbackQuery", "answerCallbackQuery", null, false),
        ExpectedSpec("/api/bot/answerInlineQuery", "answerInlineQuery", null, false),
        ExpectedSpec("/api/bot/verifyWebAppInitData", "verifyWebAppInitData", 16_384, false),
        ExpectedSpec("/api/bot/leaveChat", "leaveChat", null, true),
        ExpectedSpec("/api/bot/setMyName", "setMyName", null, false),
        ExpectedSpec("/api/bot/echo", "echo", null, false),
    )

    private fun locatePluginsRoot(): File {
        val roots = listOf(
            File("src/main/kotlin/com/maodouchat/server/plugins"),
            File("server/src/main/kotlin/com/maodouchat/server/plugins"),
        )
        return roots.firstOrNull(File::isDirectory)
            ?: error("cannot locate plugins sources from ${File(".").absolutePath}")
    }

    @Test
    fun `table matches exact path command body limit and dependency contract`() {
        assertEquals(expectedSpecs.size, BOT_JSON_ACTION_TABLE.size)
        expectedSpecs.zip(BOT_JSON_ACTION_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.path, actual.path)
            assertEquals(expected.command, actual.command)
            assertEquals(expected.maxBodyBytes, actual.maxBodyBytes)
            assertEquals(expected.requiresLeaveDeps, actual.requiresLeaveDeps)
        }
    }

    @Test
    fun `parse preserves exact error messages and field normalization`() {
        val byCommand = BOT_JSON_ACTION_TABLE.associateBy(BotJsonActionSpec::command)

        val answerCallback = assertNotNull(byCommand["answerCallbackQuery"])
        val cbOk = answerCallback.parse(buildJsonObject {
            put("callbackQueryId", "cb1")
            put("text", "done")
        }) as BotJsonActionParseResult.Ok
        assertEquals("cb1", cbOk.fields.callbackQueryId)
        assertEquals("done", cbOk.fields.text)

        val answerInline = assertNotNull(byCommand["answerInlineQuery"])
        assertEquals(
            BotJsonActionParseResult.Invalid("inlineQueryId required"),
            answerInline.parse(buildJsonObject {}),
        )
        assertEquals(
            BotJsonActionParseResult.Invalid("invalid cacheTime"),
            answerInline.parse(buildJsonObject {
                put("inlineQueryId", "iq1")
                put("cacheTime", "10")
            }),
        )
        assertEquals(
            BotJsonActionParseResult.Invalid("invalid nextOffset"),
            answerInline.parse(buildJsonObject {
                put("inlineQueryId", "iq1")
                put("nextOffset", 99)
            }),
        )
        assertEquals(
            BotJsonActionParseResult.Invalid("nextOffset too long"),
            answerInline.parse(buildJsonObject {
                put("inlineQueryId", "iq1")
                put("nextOffset", "x".repeat(BotInlineQueryRegistry.MAX_OFFSET_CHARS + 1))
            }),
        )
        val inlineOk = answerInline.parse(buildJsonObject {
            put("inlineQueryId", " iq1 ")
            put("cacheTime", JsonNull)
            put("nextOffset", " p2 ")
            put(
                "results",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("title", "Hello")
                            put("inputMessageText", "World")
                        },
                    )
                },
            )
        }) as BotJsonActionParseResult.Ok
        assertEquals("iq1", inlineOk.fields.inlineQueryId)
        assertEquals(0, inlineOk.fields.cacheTime)
        assertEquals("p2", inlineOk.fields.nextOffset)
        assertEquals("r1", inlineOk.fields.inlineResults?.single()?.id)
        assertNull(inlineOk.fields.inlineResults?.single()?.description)

        val verify = assertNotNull(byCommand["verifyWebAppInitData"])
        assertEquals(
            BotJsonActionParseResult.Invalid("invalid initData"),
            verify.parse(buildJsonObject { put("initData", "") }),
        )
        assertEquals(
            BotJsonActionParseResult.Ok(BotJsonActionFields(initData = "abc.def")),
            verify.parse(buildJsonObject { put("initData", "abc.def") }),
        )

        val leave = assertNotNull(byCommand["leaveChat"])
        assertEquals(
            BotJsonActionParseResult.Invalid("chatId required"),
            leave.parse(buildJsonObject {}),
        )
        assertEquals(
            BotJsonActionParseResult.Ok(BotJsonActionFields(chatId = "chat_1")),
            leave.parse(buildJsonObject { put("chatId", "chat_1") }),
        )

        val setMyName = assertNotNull(byCommand["setMyName"])
        assertEquals(
            BotJsonActionParseResult.Invalid("invalid name"),
            setMyName.parse(buildJsonObject {}),
        )
        assertEquals(
            BotJsonActionParseResult.Ok(BotJsonActionFields(name = "Helper")),
            setMyName.parse(buildJsonObject { put("name", "Helper") }),
        )

        val echo = assertNotNull(byCommand["echo"])
        val echoOk = echo.parse(buildJsonObject { put("text", "hi") }) as BotJsonActionParseResult.Ok
        assertEquals("hi", echoOk.fields.text)
    }

    @Test
    fun `spec init validator and registration reject invalid configurations`() = testApplication {
        val dummyParse: (kotlinx.serialization.json.JsonObject) -> BotJsonActionParseResult = {
            BotJsonActionParseResult.Ok(BotJsonActionFields())
        }
        val dummyExecute: suspend (com.maodouchat.server.plugins.BotJsonActionContext) -> Unit = {}
        assertFailsWith<IllegalArgumentException> {
            BotJsonActionSpec("/api/other/echo", "echo", parse = dummyParse, execute = dummyExecute)
        }
        assertFailsWith<IllegalArgumentException> {
            BotJsonActionSpec("/api/bot/echo", "   ", parse = dummyParse, execute = dummyExecute)
        }
        assertFailsWith<IllegalArgumentException> {
            BotJsonActionSpec("/api/bot/echo", "echo", maxBodyBytes = 0, parse = dummyParse, execute = dummyExecute)
        }
        assertFailsWith<IllegalArgumentException> {
            BotJsonActionParseResult.Invalid("   ")
        }
        val first = BotJsonActionSpec("/api/bot/echo", "echo", parse = dummyParse, execute = dummyExecute)
        assertFailsWith<IllegalArgumentException> {
            validateBotJsonActionSpecs(listOf(first, first.copy(command = "other")))
        }
        assertFailsWith<IllegalArgumentException> {
            validateBotJsonActionSpecs(listOf(first, first.copy(path = "/api/bot/other")))
        }
        val limiter = BoundedRateLimiter()
        application {
            routing {
                assertFailsWith<IllegalArgumentException> {
                    configureBotJsonActionTableRoutes(
                        specs = BOT_JSON_ACTION_TABLE.filter { it.requiresLeaveDeps },
                        botSendRateLimiter = limiter,
                    )
                }
            }
        }
    }

    @Test
    fun `legacy single route files are removed and table file exists`() {
        val root = locatePluginsRoot()
        listOf(
            "bot/routes/BotCallbackWriteRoutes.kt",
            "bot/routes/BotInlineQueryAnswerRoutes.kt",
            "bot/routes/BotWebAppVerifyRoutes.kt",
            "bot/routes/BotChatLeaveRoutes.kt",
            "bot/routes/BotGeoMiscProfileRoutes.kt",
            "bot/routes/BotPresentationEchoRoutes.kt",
        ).forEach { rel ->
            assertTrue(!File(root, rel).exists(), "$rel should be deleted after convergence")
        }
        assertTrue(File(root, "bot/table/BotJsonActionTable.kt").isFile)
    }
}
