package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_ACTION_TABLE
import com.maodouchat.server.plugins.BotActionFields
import com.maodouchat.server.plugins.BotActionParseResult
import com.maodouchat.server.plugins.BotActionSpec
import com.maodouchat.server.plugins.BoundedRateLimiter
import com.maodouchat.server.plugins.configureBotActionTableRoutes
import com.maodouchat.server.plugins.validateBotActionSpecs
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.UserRepository
import io.ktor.http.Parameters
import io.ktor.http.parametersOf
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Batch 41：`BOT_ACTION_TABLE`（3 条 Bot 动作 POST 路由）契约、校验、parse 文案与装配单测。 */
class BotActionTableTest {

    private data class ExpectedSpec(
        val path: String,
        val command: String,
        val strictJsonObject: Boolean,
        val requiresParticipantRepo: Boolean,
        val requiresTypingFanoutDeps: Boolean,
    )

    private val expectedSpecs = listOf(
        ExpectedSpec(
            path = "/api/bot/sendChatAction",
            command = "sendChatAction",
            strictJsonObject = true,
            requiresParticipantRepo = true,
            requiresTypingFanoutDeps = true,
        ),
        ExpectedSpec(
            path = "/api/bot/logEvent",
            command = "logEvent",
            strictJsonObject = true,
            requiresParticipantRepo = true,
            requiresTypingFanoutDeps = false,
        ),
        ExpectedSpec(
            path = "/api/bot/deleteUpdates",
            command = "deleteUpdates",
            strictJsonObject = false,
            requiresParticipantRepo = false,
            requiresTypingFanoutDeps = false,
        ),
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
    fun `table contains 3 unique paths and commands aligned with api bot prefix`() {
        assertEquals(3, BOT_ACTION_TABLE.size)

        val paths = BOT_ACTION_TABLE.map(BotActionSpec::path)
        assertEquals(paths.size, paths.toSet().size, "duplicate paths in BOT_ACTION_TABLE")

        val commands = BOT_ACTION_TABLE.map(BotActionSpec::command)
        assertEquals(commands.size, commands.toSet().size, "duplicate commands in BOT_ACTION_TABLE")

        BOT_ACTION_TABLE.forEach { spec ->
            assertTrue(spec.path.startsWith("/api/bot/"), "expected /api/bot/ prefix for ${spec.path}")
            assertEquals("/api/bot/${spec.command}", spec.path, "path/command alignment mismatch for ${spec.path}")
        }
    }

    @Test
    fun `every spec matches exact path command strictJsonObject and dependency flags contract`() {
        assertEquals(expectedSpecs.size, BOT_ACTION_TABLE.size)
        expectedSpecs.zip(BOT_ACTION_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.path, actual.path)
            assertEquals(expected.command, actual.command)
            assertEquals(expected.strictJsonObject, actual.strictJsonObject, "strictJsonObject mismatch for ${actual.path}")
            assertEquals(
                expected.requiresParticipantRepo,
                actual.requiresParticipantRepo,
                "requiresParticipantRepo mismatch for ${actual.path}",
            )
            assertEquals(
                expected.requiresTypingFanoutDeps,
                actual.requiresTypingFanoutDeps,
                "requiresTypingFanoutDeps mismatch for ${actual.path}",
            )
        }
    }

    @Test
    fun `spec init and validateBotActionSpecs reject invalid or duplicate entries`() {
        val dummyParse: (kotlinx.serialization.json.JsonObject?, Parameters) -> BotActionParseResult = { _, _ ->
            BotActionParseResult.Ok(BotActionFields())
        }
        val dummyExecute: suspend (com.maodouchat.server.plugins.BotActionContext) -> Unit = {}

        assertFailsWith<IllegalArgumentException> {
            BotActionSpec(
                path = "/api/other/sendChatAction",
                command = "sendChatAction",
                strictJsonObject = true,
                parse = dummyParse,
                execute = dummyExecute,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            BotActionSpec(
                path = "/api/bot/sendChatAction",
                command = "   ",
                strictJsonObject = true,
                parse = dummyParse,
                execute = dummyExecute,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            BotActionParseResult.Invalid("   ")
        }

        val first = BotActionSpec(
            path = "/api/bot/sendChatAction",
            command = "sendChatAction",
            strictJsonObject = true,
            parse = dummyParse,
            execute = dummyExecute,
        )
        val duplicatePath = first.copy(command = "otherCommand")
        val duplicateCommand = first.copy(path = "/api/bot/otherPath")

        assertFailsWith<IllegalArgumentException> {
            validateBotActionSpecs(listOf(first, duplicatePath))
        }
        assertFailsWith<IllegalArgumentException> {
            validateBotActionSpecs(listOf(first, duplicateCommand))
        }
    }

    @Test
    fun `parse preserves exact error messages defaults and fallback behavior for all 3 specs`() {
        val byCommand = BOT_ACTION_TABLE.associateBy(BotActionSpec::command)

        val sendChatAction = assertNotNull(byCommand["sendChatAction"])
        assertEquals(
            BotActionParseResult.Invalid("chatId required"),
            sendChatAction.parse(buildJsonObject {}, Parameters.Empty),
        )
        assertEquals(
            BotActionParseResult.Ok(BotActionFields(chatId = "chat_1", action = "typing")),
            sendChatAction.parse(buildJsonObject { put("chatId", "chat_1"); put("action", "   ") }, Parameters.Empty),
        )
        assertEquals(
            BotActionParseResult.Ok(BotActionFields(chatId = "chat_1", action = "upload_photo")),
            sendChatAction.parse(
                buildJsonObject { put("chatId", "chat_1"); put("action", "UPLOAD_PHOTO") },
                Parameters.Empty,
            ),
        )

        val logEvent = assertNotNull(byCommand["logEvent"])
        assertEquals(
            BotActionParseResult.Invalid("event, name, chatId and userId must be strings"),
            logEvent.parse(buildJsonObject { put("event", JsonNull) }, Parameters.Empty),
        )
        assertEquals(
            BotActionParseResult.Invalid("event, name, chatId and userId must be strings"),
            logEvent.parse(buildJsonObject { put("chatId", 123) }, Parameters.Empty),
        )
        assertEquals(
            BotActionParseResult.Ok(BotActionFields(chatId = "c1", userId = null, event = "custom")),
            logEvent.parse(buildJsonObject { put("chatId", "  c1  "); put("userId", "   ") }, Parameters.Empty),
        )
        assertEquals(
            BotActionParseResult.Ok(BotActionFields(chatId = null, userId = null, event = "evt_name")),
            logEvent.parse(buildJsonObject { put("name", "evt_name") }, Parameters.Empty),
        )

        val deleteUpdates = assertNotNull(byCommand["deleteUpdates"])
        assertEquals(
            BotActionParseResult.Invalid("upToId required"),
            deleteUpdates.parse(null, Parameters.Empty),
        )
        assertEquals(
            BotActionParseResult.Invalid("upToId required"),
            deleteUpdates.parse(buildJsonObject { put("upToId", 0) }, Parameters.Empty),
        )
        assertEquals(
            BotActionParseResult.Ok(BotActionFields(upTo = 42L)),
            deleteUpdates.parse(null, parametersOf("upToId", "42")),
        )
        assertEquals(
            BotActionParseResult.Ok(BotActionFields(upTo = 99L)),
            deleteUpdates.parse(buildJsonObject { put("offset", 99) }, parametersOf("upToId", "42")),
        )
    }

    @Test
    fun `configureBotActionTableRoutes fails fast on missing dependencies and duplicate specs`() {
        val byCommand = BOT_ACTION_TABLE.associateBy(BotActionSpec::command)
        val rateLimiter = BoundedRateLimiter()
        val participantRepo = ConversationParticipantRepository()
        val userRepo = UserRepository()
        val json = Json { ignoreUnknownKeys = true }

        // sendChatAction 缺少 participantRepo
        assertFailsWith<IllegalArgumentException> {
            testApplication {
                routing {
                    configureBotActionTableRoutes(
                        specs = listOf(assertNotNull(byCommand["sendChatAction"])),
                        botSendRateLimiter = rateLimiter,
                        userRepo = userRepo,
                        json = json,
                    )
                }
                startApplication()
            }
        }
        // sendChatAction 缺少 userRepo / json
        assertFailsWith<IllegalArgumentException> {
            testApplication {
                routing {
                    configureBotActionTableRoutes(
                        specs = listOf(assertNotNull(byCommand["sendChatAction"])),
                        botSendRateLimiter = rateLimiter,
                        conversationParticipantRepo = participantRepo,
                        json = json,
                    )
                }
                startApplication()
            }
        }
        assertFailsWith<IllegalArgumentException> {
            testApplication {
                routing {
                    configureBotActionTableRoutes(
                        specs = listOf(assertNotNull(byCommand["sendChatAction"])),
                        botSendRateLimiter = rateLimiter,
                        conversationParticipantRepo = participantRepo,
                        userRepo = userRepo,
                    )
                }
                startApplication()
            }
        }
        // logEvent 缺少 participantRepo
        assertFailsWith<IllegalArgumentException> {
            testApplication {
                routing {
                    configureBotActionTableRoutes(
                        specs = listOf(assertNotNull(byCommand["logEvent"])),
                        botSendRateLimiter = rateLimiter,
                    )
                }
                startApplication()
            }
        }
        // 重复 spec 注册失败
        val deleteSpec = assertNotNull(byCommand["deleteUpdates"])
        assertFailsWith<IllegalArgumentException> {
            testApplication {
                routing {
                    configureBotActionTableRoutes(
                        specs = listOf(deleteSpec, deleteSpec),
                        botSendRateLimiter = rateLimiter,
                    )
                }
                startApplication()
            }
        }
    }

    @Test
    fun `deleted route files are absent and assembly wiring covers all 3 commands without duplicates`() {
        val root = locatePluginsRoot()
        listOf(
            "bot/routes/BotChatActionSendRoutes.kt",
            "bot/routes/BotMediaBehaviorRoutes.kt",
        ).forEach { rel ->
            assertFalse(File(root, rel).exists(), "$rel must be deleted after migration to BOT_ACTION_TABLE")
        }
        assertTrue(
            File(root, "bot/table/BotActionTable.kt").isFile,
            "BotActionTable.kt must exist under plugins/bot/table/",
        )

        val chatActionRouting = File(root, "bot/assembly/BotChatActionRouting.kt").readText()
        val coreRouting = File(root, "bot/assembly/BotCoreRouting.kt").readText()
        assertFalse(File(root, "bot/routes/BotChatActionWriteRoutes.kt").exists())
        assertFalse(File(root, "bot/routes/BotMediaProfileRoutes.kt").exists())
        assertTrue("configureBotActionTableRoutes(" in chatActionRouting)
        assertTrue("it.command == \"sendChatAction\"" in chatActionRouting)
        assertTrue("configureBotActionTableRoutes(" in coreRouting)
        assertTrue("it.command == \"logEvent\"" in coreRouting)
        assertTrue("it.command == \"deleteUpdates\"" in coreRouting)
        assertFalse("configureBotChatActionSendRoutes" in chatActionRouting)
        assertFalse("configureBotMediaBehaviorRoutes" in coreRouting)
    }
}
