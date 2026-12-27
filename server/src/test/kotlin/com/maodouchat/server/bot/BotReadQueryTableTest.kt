package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_READ_QUERY_TABLE
import com.maodouchat.server.plugins.BotReadQuerySpec
import com.maodouchat.server.plugins.BoundedRateLimiter
import com.maodouchat.server.plugins.configureBotReadQueryTableRoutes
import com.maodouchat.server.plugins.validateBotReadQuerySpecs
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.buildJsonObject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BotReadQueryTableTest {

    private data class ExpectedSpec(
        val path: String,
        val command: String?,
        val requiresParticipantRepo: Boolean,
    )

    private val expectedSpecs = listOf(
        ExpectedSpec("/api/bot/getUpdates", "getUpdates", requiresParticipantRepo = false),
        ExpectedSpec("/api/bot/getChatIds", "getChatIds", requiresParticipantRepo = true),
        ExpectedSpec("/api/bot/chats", null, requiresParticipantRepo = true),
        ExpectedSpec("/api/bot/getMyCommands", null, requiresParticipantRepo = false),
        ExpectedSpec("/api/bot/getMyCommandsCount", "getMyCommandsCount", requiresParticipantRepo = false),
        ExpectedSpec("/api/bot/getCommandStats", "getCommandStats", requiresParticipantRepo = false),
        ExpectedSpec("/api/bot/getMyStats", "getMyStats", requiresParticipantRepo = true),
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
    fun `table matches exact path command and dependency contract`() {
        assertEquals(expectedSpecs.size, BOT_READ_QUERY_TABLE.size)
        expectedSpecs.zip(BOT_READ_QUERY_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.path, actual.path)
            assertEquals(expected.command, actual.command)
            assertEquals(expected.requiresParticipantRepo, actual.requiresParticipantRepo)
        }
        val paths = BOT_READ_QUERY_TABLE.map(BotReadQuerySpec::path)
        assertEquals(paths.size, paths.toSet().size)
        val commands = BOT_READ_QUERY_TABLE.mapNotNull(BotReadQuerySpec::command)
        assertEquals(commands.size, commands.toSet().size)
    }

    @Test
    fun `spec init and validator reject invalid or duplicate entries`() {
        val dummyExecute: suspend (com.maodouchat.server.plugins.BotReadQueryContext) -> kotlinx.serialization.json.JsonObject = {
            buildJsonObject {}
        }
        assertFailsWith<IllegalArgumentException> {
            BotReadQuerySpec("/api/other/getUpdates", "getUpdates", execute = dummyExecute)
        }
        assertFailsWith<IllegalArgumentException> {
            BotReadQuerySpec("/api/bot/", "getUpdates", execute = dummyExecute)
        }
        assertFailsWith<IllegalArgumentException> {
            BotReadQuerySpec("/api/bot/getUpdates", "   ", execute = dummyExecute)
        }
        val first = BotReadQuerySpec("/api/bot/getUpdates", "getUpdates", execute = dummyExecute)
        assertFailsWith<IllegalArgumentException> {
            validateBotReadQuerySpecs(listOf(first, first.copy(command = "other")))
        }
        assertFailsWith<IllegalArgumentException> {
            validateBotReadQuerySpecs(listOf(first, first.copy(path = "/api/bot/other")))
        }
    }

    @Test
    fun `registration requires participant repo for specs that declare it`() = testApplication {
        val limiter = BoundedRateLimiter()
        application {
            routing {
                assertFailsWith<IllegalArgumentException> {
                    configureBotReadQueryTableRoutes(
                        specs = BOT_READ_QUERY_TABLE.filter { it.requiresParticipantRepo },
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
            "bot/routes/BotCallbackQueryRoutes.kt",
            "bot/routes/BotChatMiscQueryRoutes.kt",
            "bot/routes/BotInfoChatsRoutes.kt",
            "bot/routes/BotCommandQueryRoutes.kt",
            "bot/routes/BotMessagingCommandRoutes.kt",
            "bot/routes/BotCommandStatsRoutes.kt",
            "bot/routes/BotPresentationWidgetsProbeRoutes.kt",
        ).forEach { rel ->
            assertTrue(!File(root, rel).exists(), "$rel should be deleted after convergence")
        }
        assertTrue(File(root, "bot/table/BotReadQueryTable.kt").isFile)
    }
}
