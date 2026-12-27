package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_INTERACTION_TABLE
import com.maodouchat.server.plugins.BotInteractionGuard
import com.maodouchat.server.plugins.BotInteractionPathParam
import com.maodouchat.server.plugins.BotInteractionSpec
import com.maodouchat.server.plugins.configureBotInteractionTableRoutes
import com.maodouchat.server.plugins.validateBotInteractionSpecs
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.UserRepository
import io.ktor.http.HttpMethod
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BotInteractionTableTest {

    private data class ExpectedInteractionSpec(
        val method: HttpMethod,
        val path: String,
        val command: String,
        val guardsBeforeUserId: List<BotInteractionGuard>,
        val guardsAfterUserId: List<BotInteractionGuard>,
        val pathParam: BotInteractionPathParam,
        val requiresParticipantRepo: Boolean,
        val requiresDmDeps: Boolean,
        val requiresManageDeps: Boolean,
    )

    private val expectedSpecs = listOf(
        ExpectedInteractionSpec(
            method = HttpMethod.Get,
            path = "/api/chats/{chatId}/bot-commands",
            command = "getChatBotCommands",
            guardsBeforeUserId = emptyList(),
            guardsAfterUserId = emptyList(),
            pathParam = BotInteractionPathParam("chatId", "缺少聊天 ID"),
            requiresParticipantRepo = true,
            requiresDmDeps = false,
            requiresManageDeps = false,
        ),
        ExpectedInteractionSpec(
            method = HttpMethod.Post,
            path = "/api/bots/{botId}/dm",
            command = "createBotDm",
            guardsBeforeUserId = listOf(BotInteractionGuard.MAINTENANCE),
            guardsAfterUserId = listOf(
                BotInteractionGuard.SUSPENDED,
                BotInteractionGuard.BOTS_ALLOWED,
            ),
            pathParam = BotInteractionPathParam("botId", "缺少机器人 ID"),
            requiresParticipantRepo = false,
            requiresDmDeps = true,
            requiresManageDeps = false,
        ),
        ExpectedInteractionSpec(
            method = HttpMethod.Post,
            path = "/api/chats/{chatId}/bots",
            command = "addBotToChat",
            guardsBeforeUserId = emptyList(),
            guardsAfterUserId = listOf(
                BotInteractionGuard.MAINTENANCE,
                BotInteractionGuard.BOTS_ALLOWED,
                BotInteractionGuard.SUSPENDED,
            ),
            pathParam = BotInteractionPathParam("chatId", "missing chatId"),
            requiresParticipantRepo = false,
            requiresDmDeps = false,
            requiresManageDeps = true,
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
    fun `table matches exact contract and guard order for all 3 interaction routes`() {
        assertEquals(3, expectedSpecs.size)
        assertEquals(3, BOT_INTERACTION_TABLE.size)

        val endpoints = BOT_INTERACTION_TABLE.map { it.method to it.path }
        assertEquals(endpoints.size, endpoints.toSet().size)
        val commands = BOT_INTERACTION_TABLE.map(BotInteractionSpec::command)
        assertEquals(commands.size, commands.toSet().size)

        expectedSpecs.zip(BOT_INTERACTION_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.method, actual.method, expected.command)
            assertEquals(expected.path, actual.path, expected.command)
            assertEquals(expected.command, actual.command, expected.path)
            assertEquals(expected.guardsBeforeUserId, actual.guardsBeforeUserId, expected.command)
            assertEquals(expected.guardsAfterUserId, actual.guardsAfterUserId, expected.command)
            assertEquals(expected.pathParam, actual.pathParam, expected.command)
            assertEquals(expected.requiresParticipantRepo, actual.requiresParticipantRepo, expected.command)
            assertEquals(expected.requiresDmDeps, actual.requiresDmDeps, expected.command)
            assertEquals(expected.requiresManageDeps, actual.requiresManageDeps, expected.command)
        }
    }

    @Test
    fun `spec init and validator reject invalid definitions and duplicates`() {
        assertFailsWith<IllegalArgumentException> {
            BotInteractionSpec(
                method = HttpMethod.Put,
                path = "/api/bots/{botId}/dm",
                command = "badMethod",
                pathParam = BotInteractionPathParam("botId", "missing"),
                execute = {},
            )
        }
        assertFailsWith<IllegalArgumentException> {
            BotInteractionSpec(
                method = HttpMethod.Post,
                path = "/api/bot/dm",
                command = "badPrefix",
                pathParam = BotInteractionPathParam("botId", "missing"),
                execute = {},
            )
        }
        assertFailsWith<IllegalArgumentException> {
            BotInteractionSpec(
                method = HttpMethod.Post,
                path = "/api/bots/{botId}/dm",
                command = "   ",
                pathParam = BotInteractionPathParam("botId", "missing"),
                execute = {},
            )
        }
        assertFailsWith<IllegalArgumentException> {
            BotInteractionSpec(
                method = HttpMethod.Post,
                path = "/api/bots/{botId}/dm",
                command = "badGuardOrder",
                guardsBeforeUserId = listOf(BotInteractionGuard.SUSPENDED),
                pathParam = BotInteractionPathParam("botId", "missing"),
                execute = {},
            )
        }
        assertFailsWith<IllegalArgumentException> {
            validateBotInteractionSpecs(listOf(BOT_INTERACTION_TABLE.first(), BOT_INTERACTION_TABLE.first()))
        }
        val dupCommand = BOT_INTERACTION_TABLE.first().copy(path = "/api/chats/{chatId}/other")
        assertFailsWith<IllegalArgumentException> {
            validateBotInteractionSpecs(listOf(BOT_INTERACTION_TABLE.first(), dupCommand))
        }
    }

    @Test
    fun `registrar fails fast when required dependencies are missing`() {
        val userRepo = UserRepository()
        val participantRepo = ConversationParticipantRepository()
        val byCommand = BOT_INTERACTION_TABLE.associateBy(BotInteractionSpec::command)

        assertFailsWith<IllegalArgumentException> {
            testApplication {
                routing {
                    configureBotInteractionTableRoutes(
                        specs = listOf(requireNotNull(byCommand["getChatBotCommands"])),
                        userRepo = userRepo,
                    )
                }
                startApplication()
            }
        }
        assertFailsWith<IllegalArgumentException> {
            testApplication {
                routing {
                    configureBotInteractionTableRoutes(
                        specs = listOf(requireNotNull(byCommand["createBotDm"])),
                        userRepo = userRepo,
                    )
                }
                startApplication()
            }
        }
        assertFailsWith<IllegalArgumentException> {
            testApplication {
                routing {
                    configureBotInteractionTableRoutes(
                        specs = listOf(requireNotNull(byCommand["addBotToChat"])),
                        userRepo = userRepo,
                        conversationParticipantRepo = participantRepo,
                    )
                }
                startApplication()
            }
        }
    }

    @Test
    fun `consolidated route files are removed and BotInteractionRouting wires table directly`() {
        val root = locatePluginsRoot()
        listOf(
            "bot/routes/BotInteractionQueryRoutes.kt",
            "bot/routes/BotInteractionDmRoutes.kt",
            "bot/routes/BotInteractionManageRoutes.kt",
        ).forEach { rel ->
            assertFalse(File(root, rel).exists(), "$rel must be removed after consolidation")
        }
        assertTrue(File(root, "bot/table/BotInteractionTable.kt").isFile)

        val routing = File(root, "bot/assembly/BotInteractionRouting.kt").readText()
        assertTrue("configureBotInteractionTableRoutes(" in routing)
        assertTrue("specs = BOT_INTERACTION_TABLE" in routing)
        assertFalse("configureBotInteractionQueryRoutes(" in routing)
        assertFalse("configureBotInteractionDmRoutes(" in routing)
        assertFalse("configureBotInteractionManageRoutes(" in routing)
    }
}
