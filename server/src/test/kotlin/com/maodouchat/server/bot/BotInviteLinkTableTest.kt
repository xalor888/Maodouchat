package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_INVITE_LINK_TABLE
import com.maodouchat.server.plugins.BotInviteLinkSpec
import com.maodouchat.server.plugins.BoundedRateLimiter
import com.maodouchat.server.plugins.configureBotInviteLinkTableRoutes
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.ConversationQueryRepository
import io.ktor.http.HttpMethod
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Batch 37：`BOT_INVITE_LINK_TABLE`（4 条群邀请链接 GET/POST 路由）契约、校验与装配单测。 */
class BotInviteLinkTableTest {

    private data class ExpectedSpec(
        val method: HttpMethod,
        val path: String,
        val command: String,
        val missingChatIdError: String,
    )

    private val expectedSpecs = listOf(
        ExpectedSpec(
            method = HttpMethod.Post,
            path = "/api/bot/exportChatInviteLink",
            command = "exportChatInviteLink",
            missingChatIdError = "chatId required",
        ),
        ExpectedSpec(
            method = HttpMethod.Post,
            path = "/api/bot/revokeChatInviteLink",
            command = "revokeChatInviteLink",
            missingChatIdError = "chatId required",
        ),
        ExpectedSpec(
            method = HttpMethod.Get,
            path = "/api/bot/getInviteLink",
            command = "getInviteLink",
            missingChatIdError = "chatId required",
        ),
        ExpectedSpec(
            method = HttpMethod.Get,
            path = "/api/bot/getChatInviteLink",
            command = "getChatInviteLink",
            missingChatIdError = "chatId required",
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
    fun `table contains 4 unique method-path pairs and commands aligned with api bot prefix`() {
        assertEquals(4, BOT_INVITE_LINK_TABLE.size)

        val methodPaths = BOT_INVITE_LINK_TABLE.map { it.method to it.path }
        assertEquals(methodPaths.size, methodPaths.toSet().size, "duplicate (method, path) in BOT_INVITE_LINK_TABLE")

        val commands = BOT_INVITE_LINK_TABLE.map(BotInviteLinkSpec::command)
        assertEquals(commands.size, commands.toSet().size, "duplicate commands in BOT_INVITE_LINK_TABLE")

        BOT_INVITE_LINK_TABLE.forEach { spec ->
            assertTrue(spec.method == HttpMethod.Get || spec.method == HttpMethod.Post, "unexpected method ${spec.method}")
            assertTrue(spec.path.startsWith("/api/bot/"), "expected /api/bot/ prefix for ${spec.path}")
            assertEquals("/api/bot/${spec.command}", spec.path, "path/command alignment mismatch for ${spec.path}")
        }
    }

    @Test
    fun `every spec matches exact method path command and missingChatIdError contract`() {
        assertEquals(expectedSpecs.size, BOT_INVITE_LINK_TABLE.size)
        expectedSpecs.zip(BOT_INVITE_LINK_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.method, actual.method)
            assertEquals(expected.path, actual.path)
            assertEquals(expected.command, actual.command)
            assertEquals(expected.missingChatIdError, actual.missingChatIdError)
        }
    }

    @Test
    fun `all 4 specs in table are mutually distinct`() {
        for (i in BOT_INVITE_LINK_TABLE.indices) {
            for (j in i + 1 until BOT_INVITE_LINK_TABLE.size) {
                val a = BOT_INVITE_LINK_TABLE[i]
                val b = BOT_INVITE_LINK_TABLE[j]
                assertNotEquals(a, b, "specs at index $i and $j must differ")
                assertNotEquals(a.path, b.path, "paths at index $i and $j must differ")
                assertNotEquals(a.command, b.command, "commands at index $i and $j must differ")
                assertNotEquals(a.method to a.path, b.method to b.path, "(method, path) at index $i and $j must differ")
            }
        }
    }

    @Test
    fun `table splits cleanly into 2 POST and 2 GET specs`() {
        val postCommands = BOT_INVITE_LINK_TABLE.filter { it.method == HttpMethod.Post }.map(BotInviteLinkSpec::command)
        val getCommands = BOT_INVITE_LINK_TABLE.filter { it.method == HttpMethod.Get }.map(BotInviteLinkSpec::command)
        assertEquals(listOf("exportChatInviteLink", "revokeChatInviteLink"), postCommands)
        assertEquals(listOf("getInviteLink", "getChatInviteLink"), getCommands)
    }

    @Test
    fun `spec init rejects unsupported method invalid path blank command and blank missingChatIdError`() {
        assertFailsWith<IllegalArgumentException> {
            BotInviteLinkSpec(
                method = HttpMethod.Delete,
                path = "/api/bot/exportChatInviteLink",
                command = "exportChatInviteLink",
                missingChatIdError = "chatId required",
                execute = {},
            )
        }
        assertFailsWith<IllegalArgumentException> {
            BotInviteLinkSpec(
                method = HttpMethod.Post,
                path = "/api/other/exportChatInviteLink",
                command = "exportChatInviteLink",
                missingChatIdError = "chatId required",
                execute = {},
            )
        }
        assertFailsWith<IllegalArgumentException> {
            BotInviteLinkSpec(
                method = HttpMethod.Get,
                path = "/api/bot/getInviteLink",
                command = "   ",
                missingChatIdError = "chatId required",
                execute = {},
            )
        }
        assertFailsWith<IllegalArgumentException> {
            BotInviteLinkSpec(
                method = HttpMethod.Get,
                path = "/api/bot/getChatInviteLink",
                command = "getChatInviteLink",
                missingChatIdError = "",
                execute = {},
            )
        }
    }

    @Test
    fun `registrar validates required dependencies for each command`() {
        val byCommand = BOT_INVITE_LINK_TABLE.associateBy(BotInviteLinkSpec::command)
        val participantRepo = ConversationParticipantRepository()
        val queryRepo = ConversationQueryRepository()
        val rateLimiter = BoundedRateLimiter()

        listOf("exportChatInviteLink", "revokeChatInviteLink", "getInviteLink", "getChatInviteLink").forEach { command ->
            assertFailsWith<IllegalArgumentException> {
                testApplication {
                    routing {
                        configureBotInviteLinkTableRoutes(
                            specs = listOf(assertNotNull(byCommand[command])),
                            conversationParticipantRepo = participantRepo,
                            botSendRateLimiter = rateLimiter,
                        )
                    }
                    startApplication()
                }
            }
        }
        assertFailsWith<IllegalArgumentException> {
            testApplication {
                routing {
                    configureBotInviteLinkTableRoutes(
                        specs = listOf(assertNotNull(byCommand["revokeChatInviteLink"])),
                        conversationParticipantRepo = participantRepo,
                        botSendRateLimiter = rateLimiter,
                        conversationQueryRepo = queryRepo,
                    )
                }
                startApplication()
            }
        }
    }

    @Test
    fun `deleted route files are absent and assembly wiring covers all 4 commands without duplicates`() {
        val root = locatePluginsRoot()
        val deletedFiles = listOf(
            "bot/routes/BotChatInviteLinkExportRoutes.kt",
            "bot/routes/BotChatInviteLinkRevokeRoutes.kt",
            "bot/routes/BotMediaGroupInviteRoutes.kt",
            "bot/routes/BotMessagingMemberRoutes.kt",
        )
        deletedFiles.forEach { rel ->
            assertFalse(File(root, rel).exists(), "$rel must be deleted after migration to BOT_INVITE_LINK_TABLE")
        }
        assertTrue(
            File(root, "bot/table/BotInviteLinkTable.kt").isFile,
            "BotInviteLinkTable.kt must exist under plugins/bot/table/",
        )

        val assemblyFiles = listOf(
            "bot/routes/BotChatInviteLinkRoutes.kt",
            "bot/routes/BotMediaGroupRoutes.kt",
            "bot/assembly/BotMessagingVariantsRouting.kt",
        )
        val wiredCommands = mutableListOf<String>()
        val filterBlockPattern = Regex("""BOT_INVITE_LINK_TABLE\.filter\s*\{([^}]*)\}""")
        val commandPattern = Regex("""it\.command == "([^"]+)"""")
        assemblyFiles.forEach { rel ->
            val text = File(root, rel).readText()
            assertTrue("configureBotInviteLinkTableRoutes(" in text, "$rel must call configureBotInviteLinkTableRoutes")
            val blocks = filterBlockPattern.findAll(text).toList()
            assertTrue(blocks.isNotEmpty(), "$rel must filter BOT_INVITE_LINK_TABLE")
            blocks.forEach { block ->
                commandPattern.findAll(block.groupValues[1]).forEach { m -> wiredCommands += m.groupValues[1] }
            }
        }
        assertEquals(wiredCommands.size, wiredCommands.toSet().size, "duplicate command wiring across assemblies: $wiredCommands")
        assertEquals(
            BOT_INVITE_LINK_TABLE.map(BotInviteLinkSpec::command).toSet(),
            wiredCommands.toSet(),
            "assembly wiring must cover exactly BOT_INVITE_LINK_TABLE",
        )
    }
}
