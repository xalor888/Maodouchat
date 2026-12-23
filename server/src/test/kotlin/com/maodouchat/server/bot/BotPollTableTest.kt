package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_POLL_TABLE
import com.maodouchat.server.plugins.BotPollExecuteResult
import com.maodouchat.server.plugins.BotPollInput
import com.maodouchat.server.plugins.BotPollParseInput
import com.maodouchat.server.plugins.BotPollParseResult
import com.maodouchat.server.plugins.BotPollSpec
import com.maodouchat.server.plugins.BoundedRateLimiter
import com.maodouchat.server.plugins.configureBotPollTableRoutes
import com.maodouchat.server.plugins.validateBotPollSpecs
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.parametersOf
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.put
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Batch 38：`BOT_POLL_TABLE`（`votePoll` / `getPoll`）契约、解析、校验与装配单测。 */
class BotPollTableTest {

    private data class ExpectedSpec(
        val method: HttpMethod,
        val path: String,
        val command: String,
        val requireDeliverableBeforeParse: Boolean,
    )

    private val expectedSpecs = listOf(
        ExpectedSpec(
            method = HttpMethod.Post,
            path = "/api/bot/votePoll",
            command = "votePoll",
            requireDeliverableBeforeParse = true,
        ),
        ExpectedSpec(
            method = HttpMethod.Get,
            path = "/api/bot/getPoll",
            command = "getPoll",
            requireDeliverableBeforeParse = false,
        ),
    )

    private fun dummySpec(
        method: HttpMethod = HttpMethod.Post,
        path: String = "/api/bot/votePoll",
        command: String = "votePoll",
    ): BotPollSpec = BotPollSpec(
        method = method,
        path = path,
        command = command,
        requireDeliverableBeforeParse = false,
        parse = { BotPollParseResult.Invalid("invalid") },
        execute = { BotPollExecuteResult.Failed(HttpStatusCode.BadRequest, "failed") },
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
    fun `table contains 2 unique method-path pairs and commands aligned with api bot prefix`() {
        assertEquals(2, BOT_POLL_TABLE.size)

        val methodPaths = BOT_POLL_TABLE.map { it.method to it.path }
        assertEquals(methodPaths.size, methodPaths.toSet().size, "duplicate (method, path) in BOT_POLL_TABLE")

        val commands = BOT_POLL_TABLE.map(BotPollSpec::command)
        assertEquals(commands.size, commands.toSet().size, "duplicate commands in BOT_POLL_TABLE")

        BOT_POLL_TABLE.forEach { spec ->
            assertTrue(spec.method == HttpMethod.Get || spec.method == HttpMethod.Post, "unexpected method ${spec.method}")
            assertTrue(spec.path.startsWith("/api/bot/"), "expected /api/bot/ prefix for ${spec.path}")
            assertEquals("/api/bot/${spec.command}", spec.path, "path/command alignment mismatch for ${spec.path}")
        }
        assertNotEquals(BOT_POLL_TABLE[0].method, BOT_POLL_TABLE[1].method)
        assertNotEquals(BOT_POLL_TABLE[0].path, BOT_POLL_TABLE[1].path)
    }

    @Test
    fun `every spec matches exact method path command and deliverable precheck contract`() {
        assertEquals(expectedSpecs.size, BOT_POLL_TABLE.size)
        expectedSpecs.zip(BOT_POLL_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.method, actual.method)
            assertEquals(expected.path, actual.path)
            assertEquals(expected.command, actual.command)
            assertEquals(expected.requireDeliverableBeforeParse, actual.requireDeliverableBeforeParse)
        }
    }

    @Test
    fun `votePoll parse maps Ok InvalidOptionIndexes and Required to exact 400 messages`() {
        val voteSpec = assertNotNull(BOT_POLL_TABLE.find { it.command == "votePoll" })

        // Ok: optionIndexes 数组
        assertEquals(
            BotPollParseResult.Ok(BotPollInput(pollId = "poll_1", optionIndexes = listOf(0, 2))),
            voteSpec.parse(
                BotPollParseInput.Body(
                    buildJsonObject {
                        put("pollId", "poll_1")
                        put("optionIndexes", buildJsonArray { add(0); add(2) })
                    },
                ),
            ),
        )
        // Ok: 单个 optionIndex + 无 trim
        assertEquals(
            BotPollParseResult.Ok(BotPollInput(pollId = " poll_2 ", optionIndexes = listOf(1))),
            voteSpec.parse(
                BotPollParseInput.Body(
                    buildJsonObject {
                        put("pollId", " poll_2 ")
                        put("optionIndex", 1)
                    },
                ),
            ),
        )
        // Ok: 显式 JsonNull 透传为字面量 "null"（与原 parseBotVotePollFields 逐字一致）
        assertEquals(
            BotPollParseResult.Ok(BotPollInput(pollId = "null", optionIndexes = listOf(0))),
            voteSpec.parse(
                BotPollParseInput.Body(
                    buildJsonObject {
                        put("pollId", JsonNull)
                        put("optionIndex", 0)
                    },
                ),
            ),
        )

        // InvalidOptionIndexes -> "invalid optionIndexes"
        val invalidIndexPayloads = listOf(
            buildJsonObject {
                put("pollId", "poll_1")
                put("optionIndexes", buildJsonArray { add(-1) })
            },
            buildJsonObject {
                put("pollId", "poll_1")
                put("optionIndexes", buildJsonArray { add(0); add("bad") })
            },
        )
        invalidIndexPayloads.forEach { payload ->
            assertEquals(
                BotPollParseResult.Invalid("invalid optionIndexes"),
                voteSpec.parse(BotPollParseInput.Body(payload)),
                "expected invalid optionIndexes for $payload",
            )
        }

        // Required -> "pollId/optionIndexes required"
        val requiredPayloads = listOf(
            buildJsonObject {},
            buildJsonObject {
                put("pollId", "   ")
                put("optionIndex", 0)
            },
            buildJsonObject {
                put("pollId", "poll_1")
                put("optionIndexes", buildJsonArray {})
            },
            buildJsonObject {
                put("pollId", "poll_1")
                put("optionIndex", -1)
            },
        )
        requiredPayloads.forEach { payload ->
            assertEquals(
                BotPollParseResult.Invalid("pollId/optionIndexes required"),
                voteSpec.parse(BotPollParseInput.Body(payload)),
                "expected pollId/optionIndexes required for $payload",
            )
        }
    }

    @Test
    fun `getPoll parse handles valid pollId and rejects missing or blank with exact 400 message`() {
        val getSpec = assertNotNull(BOT_POLL_TABLE.find { it.command == "getPoll" })

        assertEquals(
            BotPollParseResult.Ok(BotPollInput(pollId = "poll_1")),
            getSpec.parse(BotPollParseInput.Query(parametersOf("pollId", "poll_1"))),
        )
        assertEquals(
            BotPollParseResult.Ok(BotPollInput(pollId = " poll_1 ")),
            getSpec.parse(BotPollParseInput.Query(parametersOf("pollId", " poll_1 "))),
        )
        listOf(
            Parameters.Empty,
            parametersOf("pollId", ""),
            parametersOf("pollId", "   \t"),
        ).forEach { params ->
            assertEquals(
                BotPollParseResult.Invalid("pollId required"),
                getSpec.parse(BotPollParseInput.Query(params)),
                "expected pollId required for $params",
            )
        }
    }

    @Test
    fun `BotPollSpec init rejects unsupported method invalid path and blank command`() {
        assertFailsWith<IllegalArgumentException> {
            dummySpec(method = HttpMethod.Put)
        }
        assertFailsWith<IllegalArgumentException> {
            dummySpec(path = "/api/polls/votePoll")
        }
        assertFailsWith<IllegalArgumentException> {
            dummySpec(path = "/api/bot/   ")
        }
        assertFailsWith<IllegalArgumentException> {
            dummySpec(command = "   ")
        }
    }

    @Test
    fun `validateBotPollSpecs rejects duplicate method-path or duplicate command`() {
        assertFailsWith<IllegalArgumentException> {
            validateBotPollSpecs(
                listOf(
                    dummySpec(method = HttpMethod.Post, path = "/api/bot/a", command = "a"),
                    dummySpec(method = HttpMethod.Post, path = "/api/bot/a", command = "b"),
                ),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            validateBotPollSpecs(
                listOf(
                    dummySpec(method = HttpMethod.Post, path = "/api/bot/a", command = "dup"),
                    dummySpec(method = HttpMethod.Get, path = "/api/bot/b", command = "dup"),
                ),
            )
        }
        // Same path with different method and command is allowed by method+path uniqueness.
        validateBotPollSpecs(
            listOf(
                dummySpec(method = HttpMethod.Post, path = "/api/bot/poll", command = "postPoll"),
                dummySpec(method = HttpMethod.Get, path = "/api/bot/poll", command = "getPoll2"),
            ),
        )
    }

    @Test
    fun `configureBotPollTableRoutes fails fast when getPoll misses repo or specs duplicate`() {
        val rateLimiter = BoundedRateLimiter()
        val getSpec = assertNotNull(BOT_POLL_TABLE.find { it.command == "getPoll" })

        assertFailsWith<IllegalArgumentException> {
            testApplication {
                routing {
                    configureBotPollTableRoutes(
                        specs = listOf(getSpec),
                        botSendRateLimiter = rateLimiter,
                        conversationParticipantRepo = null,
                    )
                }
                startApplication()
            }
        }
        assertFailsWith<IllegalArgumentException> {
            testApplication {
                routing {
                    configureBotPollTableRoutes(
                        specs = listOf(
                            dummySpec(method = HttpMethod.Post, path = "/api/bot/votePoll", command = "votePoll"),
                            dummySpec(method = HttpMethod.Post, path = "/api/bot/votePoll", command = "votePoll2"),
                        ),
                        botSendRateLimiter = rateLimiter,
                    )
                }
                startApplication()
            }
        }
    }

    @Test
    fun `deleted BotPollVoteRoutes is absent and BotPollRouting wires BOT_POLL_TABLE`() {
        val root = locatePluginsRoot()
        assertFalse(
            File(root, "bot/routes/BotPollVoteRoutes.kt").exists(),
            "BotPollVoteRoutes.kt must be deleted after migration to BOT_POLL_TABLE",
        )
        assertTrue(
            File(root, "bot/table/BotPollTable.kt").isFile,
            "BotPollTable.kt must exist under plugins/bot/table/",
        )
        val assembly = File(root, "bot/assembly/BotPollRouting.kt").readText()
        assertTrue("configureBotPollTableRoutes(" in assembly)
        assertTrue("specs = BOT_POLL_TABLE" in assembly)
        assertFalse("configureBotPollVoteRoutes(" in assembly)
    }
}
