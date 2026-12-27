package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_MESSAGE_MUTATION_TABLE
import com.maodouchat.server.plugins.BotMessageMutationFeatureGate
import com.maodouchat.server.plugins.BotMessageMutationFields
import com.maodouchat.server.plugins.BotMessageMutationParseResult
import com.maodouchat.server.plugins.BotMessageMutationSpec
import com.maodouchat.server.plugins.BoundedRateLimiter
import com.maodouchat.server.plugins.appendBotMessageMeta
import com.maodouchat.server.plugins.configureBotMessageMutationTableRoutes
import com.maodouchat.server.plugins.validateBotMessageMutationSpecs
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.ServiceMessageRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.messaging.v2.MessagingV2Repository
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Batch 39：`BOT_MESSAGE_MUTATION_TABLE`（4 条消息变更 POST 路由）契约、校验与装配单测。 */
class BotMessageMutationTableTest {

    private data class ExpectedSpec(
        val path: String,
        val command: String,
        val disabledError: String?,
        val requiresStarMessageRepo: Boolean,
        val requiresFanoutDeps: Boolean,
    )

    private val expectedSpecs = listOf(
        ExpectedSpec(
            path = "/api/bot/setMessageReaction",
            command = "setMessageReaction",
            disabledError = "reactions_disabled",
            requiresStarMessageRepo = false,
            requiresFanoutDeps = true,
        ),
        ExpectedSpec(
            path = "/api/bot/editMessage",
            command = "editMessage",
            disabledError = "message_edit_disabled",
            requiresStarMessageRepo = false,
            requiresFanoutDeps = true,
        ),
        ExpectedSpec(
            path = "/api/bot/deleteMessage",
            command = "deleteMessage",
            disabledError = null,
            requiresStarMessageRepo = false,
            requiresFanoutDeps = true,
        ),
        ExpectedSpec(
            path = "/api/bot/starMessage",
            command = "starMessage",
            disabledError = "starring_disabled",
            requiresStarMessageRepo = true,
            requiresFanoutDeps = false,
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
    fun `table contains 4 unique paths and commands aligned with api bot prefix`() {
        assertEquals(4, BOT_MESSAGE_MUTATION_TABLE.size)

        val paths = BOT_MESSAGE_MUTATION_TABLE.map(BotMessageMutationSpec::path)
        assertEquals(paths.size, paths.toSet().size, "duplicate paths in BOT_MESSAGE_MUTATION_TABLE")

        val commands = BOT_MESSAGE_MUTATION_TABLE.map(BotMessageMutationSpec::command)
        assertEquals(commands.size, commands.toSet().size, "duplicate commands in BOT_MESSAGE_MUTATION_TABLE")

        BOT_MESSAGE_MUTATION_TABLE.forEach { spec ->
            assertTrue(spec.path.startsWith("/api/bot/"), "expected /api/bot/ prefix for ${spec.path}")
            assertEquals("/api/bot/${spec.command}", spec.path, "path/command alignment mismatch for ${spec.path}")
        }
    }

    @Test
    fun `every spec matches exact path command featureGate and dependency flags contract`() {
        assertEquals(expectedSpecs.size, BOT_MESSAGE_MUTATION_TABLE.size)
        expectedSpecs.zip(BOT_MESSAGE_MUTATION_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.path, actual.path)
            assertEquals(expected.command, actual.command)
            assertEquals(expected.disabledError, actual.featureGate?.disabledError)
            assertEquals(expected.requiresStarMessageRepo, actual.requiresStarMessageRepo)
            assertEquals(expected.requiresFanoutDeps, actual.requiresFanoutDeps)
        }
    }

    @Test
    fun `all 4 specs in table are mutually distinct`() {
        for (i in BOT_MESSAGE_MUTATION_TABLE.indices) {
            for (j in i + 1 until BOT_MESSAGE_MUTATION_TABLE.size) {
                val a = BOT_MESSAGE_MUTATION_TABLE[i]
                val b = BOT_MESSAGE_MUTATION_TABLE[j]
                assertNotEquals(a, b, "specs at index $i and $j must differ")
                assertNotEquals(a.path, b.path, "paths at index $i and $j must differ")
                assertNotEquals(a.command, b.command, "commands at index $i and $j must differ")
            }
        }
    }

    @Test
    fun `parse rejects missing blank or invalid parameters with exact 400 messages`() {
        val byCommand = BOT_MESSAGE_MUTATION_TABLE.associateBy(BotMessageMutationSpec::command)
        val react = assertNotNull(byCommand["setMessageReaction"])
        val edit = assertNotNull(byCommand["editMessage"])
        val delete = assertNotNull(byCommand["deleteMessage"])
        val star = assertNotNull(byCommand["starMessage"])

        // setMessageReaction: 双必填先于白名单，缺失/空白 → "messageId/emoji required"，不支持 → "unsupported emoji"
        assertEquals(
            BotMessageMutationParseResult.Invalid("messageId/emoji required"),
            react.parse(buildJsonObject {}),
        )
        assertEquals(
            BotMessageMutationParseResult.Invalid("messageId/emoji required"),
            react.parse(buildJsonObject { put("messageId", "m1"); put("emoji", "   ") }),
        )
        assertEquals(
            BotMessageMutationParseResult.Invalid("messageId/emoji required"),
            react.parse(buildJsonObject { put("messageId", "   "); put("emoji", "\uD83D\uDC4D") }),
        )
        assertEquals(
            BotMessageMutationParseResult.Invalid("unsupported emoji"),
            react.parse(buildJsonObject { put("messageId", "m1"); put("emoji", "not-an-emoji") }),
        )

        // editMessage: messageId/text 任一缺失或空白 → "messageId/text required"
        assertEquals(
            BotMessageMutationParseResult.Invalid("messageId/text required"),
            edit.parse(buildJsonObject {}),
        )
        assertEquals(
            BotMessageMutationParseResult.Invalid("messageId/text required"),
            edit.parse(buildJsonObject { put("messageId", "m1"); put("text", "   ") }),
        )
        assertEquals(
            BotMessageMutationParseResult.Invalid("messageId/text required"),
            edit.parse(buildJsonObject { put("messageId", "   "); put("text", "hello") }),
        )

        // deleteMessage: chatId/messageId 任一缺失或空白 → "chatId/messageId required"
        assertEquals(
            BotMessageMutationParseResult.Invalid("chatId/messageId required"),
            delete.parse(buildJsonObject {}),
        )
        assertEquals(
            BotMessageMutationParseResult.Invalid("chatId/messageId required"),
            delete.parse(buildJsonObject { put("chatId", "c1"); put("messageId", "   ") }),
        )
        assertEquals(
            BotMessageMutationParseResult.Invalid("chatId/messageId required"),
            delete.parse(buildJsonObject { put("chatId", "   "); put("messageId", "m1") }),
        )

        // starMessage: messageId 缺失或空白 → "messageId required"
        assertEquals(
            BotMessageMutationParseResult.Invalid("messageId required"),
            star.parse(buildJsonObject {}),
        )
        assertEquals(
            BotMessageMutationParseResult.Invalid("messageId required"),
            star.parse(buildJsonObject { put("messageId", "   ") }),
        )
    }

    @Test
    fun `parse preserves valid fields and exact trim or non-trim semantics`() {
        val byCommand = BOT_MESSAGE_MUTATION_TABLE.associateBy(BotMessageMutationSpec::command)
        val react = assertNotNull(byCommand["setMessageReaction"])
        val edit = assertNotNull(byCommand["editMessage"])
        val delete = assertNotNull(byCommand["deleteMessage"])
        val star = assertNotNull(byCommand["starMessage"])

        // setMessageReaction: emoji 会 trim
        assertEquals(
            BotMessageMutationParseResult.Ok(
                BotMessageMutationFields(messageId = "m1", emoji = "\uD83D\uDC4D"),
            ),
            react.parse(buildJsonObject { put("messageId", "m1"); put("emoji", " \uD83D\uDC4D ") }),
        )

        // editMessage: 支持 reply_markup / inline_keyboard / force_reply
        val editResult = edit.parse(
            buildJsonObject {
                put("messageId", "m1")
                put("text", "updated")
                put(
                    "reply_markup",
                    buildJsonObject {
                        put(
                            "inline_keyboard",
                            JsonArray(
                                listOf(
                                    JsonArray(
                                        listOf(
                                            buildJsonObject {
                                                put("text", "Open")
                                                put("callback_data", "open:1")
                                            },
                                        ),
                                    ),
                                ),
                            ),
                        )
                        put("force_reply", true)
                    },
                )
            },
        )
        assertEquals(
            BotMessageMutationParseResult.Ok(
                BotMessageMutationFields(
                    messageId = "m1",
                    text = "updated",
                    keyboardRows = listOf(listOf(mapOf("text" to "Open", "callbackData" to "open:1"))),
                    forceReply = true,
                ),
            ),
            editResult,
        )

        // deleteMessage: 无 trim，且显式 JsonNull 转为字面量 "null"
        assertEquals(
            BotMessageMutationParseResult.Ok(
                BotMessageMutationFields(messageId = " m1 ", chatId = "null"),
            ),
            delete.parse(buildJsonObject { put("chatId", JsonNull); put("messageId", " m1 ") }),
        )

        // starMessage: 无 trim，原样保留前后空格
        assertEquals(
            BotMessageMutationParseResult.Ok(
                BotMessageMutationFields(messageId = " m1 "),
            ),
            star.parse(buildJsonObject { put("messageId", " m1 ") }),
        )
    }

    @Test
    fun `spec init and validateBotMessageMutationSpecs reject invalid or duplicate entries`() {
        val dummyParse: (kotlinx.serialization.json.JsonObject) -> BotMessageMutationParseResult =
            { BotMessageMutationParseResult.Invalid("err") }
        val dummyExecute: suspend (com.maodouchat.server.plugins.BotMessageMutationContext) -> Unit = {}

        assertFailsWith<IllegalArgumentException> {
            BotMessageMutationSpec(
                path = "/api/other/editMessage",
                command = "editMessage",
                parse = dummyParse,
                execute = dummyExecute,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            BotMessageMutationSpec(
                path = "/api/bot/editMessage",
                command = "   ",
                parse = dummyParse,
                execute = dummyExecute,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            BotMessageMutationFeatureGate(isEnabled = { true }, disabledError = "  ")
        }
        assertFailsWith<IllegalArgumentException> {
            BotMessageMutationParseResult.Invalid("")
        }

        val first = BotMessageMutationSpec(
            path = "/api/bot/foo",
            command = "foo",
            parse = dummyParse,
            execute = dummyExecute,
        )
        val duplicatePath = first.copy(command = "bar")
        val duplicateCommand = first.copy(path = "/api/bot/bar")

        assertFailsWith<IllegalArgumentException> {
            validateBotMessageMutationSpecs(listOf(first, duplicatePath))
        }
        assertFailsWith<IllegalArgumentException> {
            validateBotMessageMutationSpecs(listOf(first, duplicateCommand))
        }
    }

    @Test
    fun `registrar validates required dependencies and rejects duplicate specs`() {
        val byCommand = BOT_MESSAGE_MUTATION_TABLE.associateBy(BotMessageMutationSpec::command)
        val serviceMessageRepo = ServiceMessageRepository()
        val participantRepo = ConversationParticipantRepository()
        val rateLimiter = BoundedRateLimiter()
        val userRepo = UserRepository()
        val json = Json { ignoreUnknownKeys = true }
        val v2Repo = MessagingV2Repository()

        // starMessage 缺少 starMessageRepo
        assertFailsWith<IllegalArgumentException> {
            testApplication {
                routing {
                    configureBotMessageMutationTableRoutes(
                        specs = listOf(assertNotNull(byCommand["starMessage"])),
                        serviceMessageRepo = serviceMessageRepo,
                        conversationParticipantRepo = participantRepo,
                        botSendRateLimiter = rateLimiter,
                    )
                }
                startApplication()
            }
        }

        // fanout 依赖缺失
        listOf("setMessageReaction", "editMessage", "deleteMessage").forEach { command ->
            assertFailsWith<IllegalArgumentException> {
                testApplication {
                    routing {
                        configureBotMessageMutationTableRoutes(
                            specs = listOf(assertNotNull(byCommand[command])),
                            serviceMessageRepo = serviceMessageRepo,
                            conversationParticipantRepo = participantRepo,
                            botSendRateLimiter = rateLimiter,
                        )
                    }
                    startApplication()
                }
            }
        }

        // 重复 spec 注册失败
        val react = assertNotNull(byCommand["setMessageReaction"])
        assertFailsWith<IllegalArgumentException> {
            testApplication {
                routing {
                    configureBotMessageMutationTableRoutes(
                        specs = listOf(react, react),
                        serviceMessageRepo = serviceMessageRepo,
                        conversationParticipantRepo = participantRepo,
                        botSendRateLimiter = rateLimiter,
                        userRepo = userRepo,
                        json = json,
                        messagingV2Repository = v2Repo,
                    )
                }
                startApplication()
            }
        }
    }

    @Test
    fun `appendBotMessageMeta preserves exact meta format and key order`() {
        assertEquals("hello", appendBotMessageMeta("hello", keyboardRows = null, forceReply = false))
        assertEquals("hello", appendBotMessageMeta("hello", keyboardRows = emptyList(), forceReply = false))
        assertEquals(
            """hello<meta>{"forceReply":true}</meta>""",
            appendBotMessageMeta("hello", keyboardRows = null, forceReply = true),
        )
        assertEquals(
            """hello<meta>{"inlineKeyboard":[[{"text":"Open","callbackData":"open_1"}]],"forceReply":true}</meta>""",
            appendBotMessageMeta(
                "hello",
                keyboardRows = listOf(listOf(mapOf("text" to "Open", "callbackData" to "open_1"))),
                forceReply = true,
            ),
        )
        assertEquals(
            """hello<meta>{"inlineKeyboard":[[{"text":"MissingData","callbackData":""}]]}</meta>""",
            appendBotMessageMeta(
                "hello",
                keyboardRows = listOf(listOf(mapOf("text" to "MissingData"))),
                forceReply = false,
            ),
        )
    }

    @Test
    fun `deleted route files are absent and assembly wiring covers all 4 commands without duplicates`() {
        val root = locatePluginsRoot()
        val deletedFiles = listOf(
            "bot/routes/BotReactionCoreRoutes.kt",
            "bot/routes/BotCoreEditRoutes.kt",
            "bot/routes/BotChatDeleteMessageRoutes.kt",
            "bot/routes/BotChatMiscWriteRoutes.kt",
        )
        deletedFiles.forEach { rel ->
            assertFalse(File(root, rel).exists(), "$rel must be deleted after migration to BOT_MESSAGE_MUTATION_TABLE")
        }
        assertTrue(
            File(root, "bot/table/BotMessageMutationTable.kt").isFile,
            "BotMessageMutationTable.kt must exist under plugins/bot/table/",
        )

        val assemblyFiles = listOf(
            "bot/assembly/BotReactionRouting.kt",
            "bot/assembly/BotCoreRouting.kt",
            "bot/assembly/BotChatModerationRouting.kt",
            "bot/assembly/BotChatMiscRouting.kt",
        )
        val wiredCommands = mutableListOf<String>()
        val commandPattern = Regex("""configureBotMessageMutationTableRoutes\([\s\S]*?it\.command == "([^"]+)"""")
        assemblyFiles.forEach { rel ->
            val text = File(root, rel).readText()
            assertTrue(
                "configureBotMessageMutationTableRoutes(" in text,
                "$rel must call configureBotMessageMutationTableRoutes",
            )
            commandPattern.findAll(text).forEach { m -> wiredCommands += m.groupValues[1] }
        }
        assertEquals(wiredCommands.size, wiredCommands.toSet().size, "duplicate command wiring: $wiredCommands")
        assertEquals(
            BOT_MESSAGE_MUTATION_TABLE.map(BotMessageMutationSpec::command).toSet(),
            wiredCommands.toSet(),
            "assembly wiring must cover exactly BOT_MESSAGE_MUTATION_TABLE",
        )
    }
}
