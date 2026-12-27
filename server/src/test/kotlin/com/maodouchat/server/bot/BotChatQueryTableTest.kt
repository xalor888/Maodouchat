package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BoundedRateLimiter
import com.maodouchat.server.plugins.BOT_CHAT_QUERY_TABLE
import com.maodouchat.server.plugins.BotChatQuerySpec
import com.maodouchat.server.plugins.ExtraParam
import com.maodouchat.server.plugins.configureBotChatQueryTableRoutes
import com.maodouchat.server.repository.ConversationParticipantRepository
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Batch 35：`BOT_CHAT_QUERY_TABLE`（5 条只读会话查询路由）契约、校验与装配单测。 */
class BotChatQueryTableTest {

    private data class ExpectedSpec(
        val path: String,
        val command: String,
        val missingChatIdError: String,
        val extraParam: ExtraParam?,
        val logUserId: Boolean,
    )

    private val expectedSpecs = listOf(
        ExpectedSpec(
            path = "/api/bot/getChatAdministrators",
            command = "getChatAdministrators",
            missingChatIdError = "chatId required",
            extraParam = null,
            logUserId = false,
        ),
        ExpectedSpec(
            path = "/api/bot/getChatPins",
            command = "getChatPins",
            missingChatIdError = "chatId required",
            extraParam = null,
            logUserId = false,
        ),
        ExpectedSpec(
            path = "/api/bot/getChatHistory",
            command = "getChatHistory",
            missingChatIdError = "chatId required",
            extraParam = null,
            logUserId = false,
        ),
        ExpectedSpec(
            path = "/api/bot/listChatPolls",
            command = "listChatPolls",
            missingChatIdError = "chatId required",
            extraParam = null,
            logUserId = false,
        ),
        ExpectedSpec(
            path = "/api/bot/getChatMember",
            command = "getChatMember",
            missingChatIdError = "chatId/userId required",
            extraParam = ExtraParam(name = "userId", missingError = "chatId/userId required"),
            logUserId = true,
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
    fun `table contains 5 unique paths and commands aligned with api bot prefix`() {
        assertEquals(5, BOT_CHAT_QUERY_TABLE.size)

        val paths = BOT_CHAT_QUERY_TABLE.map(BotChatQuerySpec::path)
        assertEquals(paths.size, paths.toSet().size, "duplicate paths in BOT_CHAT_QUERY_TABLE")

        val commands = BOT_CHAT_QUERY_TABLE.map(BotChatQuerySpec::command)
        assertEquals(commands.size, commands.toSet().size, "duplicate commands in BOT_CHAT_QUERY_TABLE")

        BOT_CHAT_QUERY_TABLE.forEach { spec ->
            assertTrue(spec.path.startsWith("/api/bot/"), "expected /api/bot/ prefix for ${spec.path}")
            assertEquals("/api/bot/${spec.command}", spec.path, "path/command alignment mismatch for ${spec.path}")
        }
    }

    @Test
    fun `every spec matches exact path command missingChatIdError extraParam and logUserId contract`() {
        assertEquals(expectedSpecs.size, BOT_CHAT_QUERY_TABLE.size)
        expectedSpecs.zip(BOT_CHAT_QUERY_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.path, actual.path)
            assertEquals(expected.command, actual.command)
            assertEquals(expected.missingChatIdError, actual.missingChatIdError)
            assertEquals(expected.extraParam, actual.extraParam)
            assertEquals(expected.logUserId, actual.logUserId)
        }
    }

    @Test
    fun `only getChatMember declares extraParam and logs userId`() {
        val withExtra = BOT_CHAT_QUERY_TABLE.filter { it.extraParam != null }
        assertEquals(listOf("/api/bot/getChatMember"), withExtra.map(BotChatQuerySpec::path))

        val member = assertNotNull(BOT_CHAT_QUERY_TABLE.find { it.command == "getChatMember" })
        assertEquals(ExtraParam(name = "userId", missingError = "chatId/userId required"), member.extraParam)
        assertTrue(member.logUserId)

        val others = BOT_CHAT_QUERY_TABLE.filter { it.command != "getChatMember" }
        assertEquals(4, others.size)
        others.forEach { spec ->
            assertNull(spec.extraParam, "${spec.path} must not declare extraParam")
            assertFalse(spec.logUserId, "${spec.path} must log null instead of userId")
        }
    }

    @Test
    fun `BotChatQuerySpec init rejects invalid path blank command blank error or logUserId without extraParam`() {
        assertFailsWith<IllegalArgumentException> {
            BotChatQuerySpec(
                path = "/api/chats/getChatPins",
                command = "getChatPins",
                missingChatIdError = "chatId required",
                logUserId = false,
                execute = { null },
            )
        }
        assertFailsWith<IllegalArgumentException> {
            BotChatQuerySpec(
                path = "/api/bot/getChatPins",
                command = "   ",
                missingChatIdError = "chatId required",
                logUserId = false,
                execute = { null },
            )
        }
        assertFailsWith<IllegalArgumentException> {
            BotChatQuerySpec(
                path = "/api/bot/getChatPins",
                command = "getChatPins",
                missingChatIdError = "",
                logUserId = false,
                execute = { null },
            )
        }
        assertFailsWith<IllegalArgumentException> {
            BotChatQuerySpec(
                path = "/api/bot/getChatMember",
                command = "getChatMember",
                missingChatIdError = "chatId/userId required",
                extraParam = null,
                logUserId = true,
                execute = { null },
            )
        }
    }

    @Test
    fun `ExtraParam init rejects blank name or blank missingError`() {
        assertFailsWith<IllegalArgumentException> {
            ExtraParam(name = "   ", missingError = "userId required")
        }
        assertFailsWith<IllegalArgumentException> {
            ExtraParam(name = "userId", missingError = "")
        }
    }

    @Test
    fun `configureBotChatQueryTableRoutes fails fast when required repo is omitted`() {
        val participantRepo = ConversationParticipantRepository()
        val rateLimiter = BoundedRateLimiter()

        val pinsSpec = BOT_CHAT_QUERY_TABLE.filter { it.command == "getChatPins" }
        val historySpec = BOT_CHAT_QUERY_TABLE.filter { it.command == "getChatHistory" }

        assertFailsWith<IllegalArgumentException> {
            testApplication {
                routing {
                    configureBotChatQueryTableRoutes(
                        specs = pinsSpec,
                        conversationParticipantRepo = participantRepo,
                        botSendRateLimiter = rateLimiter,
                        pinnedMessageRepo = null,
                    )
                }
                startApplication()
            }
        }
        assertFailsWith<IllegalArgumentException> {
            testApplication {
                routing {
                    configureBotChatQueryTableRoutes(
                        specs = historySpec,
                        conversationParticipantRepo = participantRepo,
                        botSendRateLimiter = rateLimiter,
                        serviceMessageRepo = null,
                    )
                }
                startApplication()
            }
        }
    }

    @Test
    fun `deleted route files are absent and assembly wiring covers all 5 commands without duplicates`() {
        val root = locatePluginsRoot()
        val deletedFiles = listOf(
            "bot/routes/BotChatAdminQueryRoutes.kt",
            "bot/routes/BotChatActionQueryRoutes.kt",
            "bot/routes/BotGeoQueryRoutes.kt",
            "bot/routes/BotMemberQueryRoutes.kt",
        )
        deletedFiles.forEach { rel ->
            assertFalse(File(root, rel).exists(), "$rel must be deleted after migration to BOT_CHAT_QUERY_TABLE")
        }

        val assemblyFiles = listOf(
            "bot/assembly/BotChatAdminRouting.kt",
            "bot/assembly/BotChatActionRouting.kt",
            "bot/assembly/BotGeoRouting.kt",
            "bot/assembly/BotMemberRouting.kt",
        )
        val wiredCommands = mutableListOf<String>()
        val commandPattern = Regex("""it\.command == "([^"]+)"""")
        // 只看 configureBotChatQueryTableRoutes(...) 调用块内的过滤条件：同文件里还装配了
        // BOT_ACTION_TABLE / BOT_MEMBER_MODERATION_TABLE（sendChatAction / restrictChatMember 等），
        // 它们不属于 BOT_CHAT_QUERY_TABLE 的覆盖集合。
        val queryCallPattern = Regex("""configureBotChatQueryTableRoutes\s*\((.*?)\)""", RegexOption.DOT_MATCHES_ALL)
        assemblyFiles.forEach { rel ->
            val text = File(root, rel).readText()
            val callBlock = queryCallPattern.find(text)?.groupValues?.get(1)
            assertNotNull(callBlock, "$rel must call configureBotChatQueryTableRoutes")
            commandPattern.findAll(callBlock).forEach { m -> wiredCommands += m.groupValues[1] }
        }
        assertEquals(wiredCommands.size, wiredCommands.toSet().size, "duplicate command wiring across assemblies: $wiredCommands")
        assertEquals(
            BOT_CHAT_QUERY_TABLE.map(BotChatQuerySpec::command).toSet(),
            wiredCommands.toSet(),
            "assembly wiring must cover exactly BOT_CHAT_QUERY_TABLE",
        )
    }
}
