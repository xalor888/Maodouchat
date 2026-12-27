package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_ENTITY_READ_TABLE
import com.maodouchat.server.plugins.BotEntityLookupResult
import com.maodouchat.server.plugins.BotEntityPayloadResult
import com.maodouchat.server.plugins.BotEntityReadSpec
import com.maodouchat.server.plugins.BoundedRateLimiter
import com.maodouchat.server.plugins.configureBotEntityReadTableRoutes
import com.maodouchat.server.plugins.validateBotEntityReadSpecs
import com.maodouchat.server.repository.ConversationParticipantRepository
import io.ktor.http.parametersOf
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.buildJsonObject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BotEntityReadTableTest {

    private fun locatePluginsRoot(): File {
        val roots = listOf(
            File("src/main/kotlin/com/maodouchat/server/plugins"),
            File("server/src/main/kotlin/com/maodouchat/server/plugins"),
        )
        return roots.firstOrNull(File::isDirectory)
            ?: error("cannot locate plugins sources from ${File(".").absolutePath}")
    }

    @Test
    fun `table matches exact path command error and parse contract`() {
        assertEquals(2, BOT_ENTITY_READ_TABLE.size)
        val getChat = BOT_ENTITY_READ_TABLE[0]
        assertEquals("/api/bot/getChat", getChat.path)
        assertNull(getChat.command)
        assertEquals("chatId required", getChat.missingIdError)
        assertTrue(getChat.requiresConversationQueryRepo)
        assertTrue(!getChat.requiresServiceMessageRepo)
        assertNull(getChat.parseId(parametersOf("chatId", "   ")))
        assertEquals("c1", getChat.parseId(parametersOf("chatId", "c1")))

        val getFile = BOT_ENTITY_READ_TABLE[1]
        assertEquals("/api/bot/getFile", getFile.path)
        assertEquals("getFile", getFile.command)
        assertEquals("messageId or fileId required", getFile.missingIdError)
        assertTrue(!getFile.requiresConversationQueryRepo)
        assertTrue(getFile.requiresServiceMessageRepo)
        assertNull(getFile.parseId(parametersOf()))
        assertEquals("m1", getFile.parseId(parametersOf("messageId", "m1")))
        assertEquals("f1", getFile.parseId(parametersOf("fileId", "f1")))
    }

    @Test
    fun `spec init and validator reject invalid or duplicate entries`() {
        val resolve: suspend (com.maodouchat.server.plugins.BotEntityReadContext, String) -> BotEntityLookupResult = { _, _ ->
            BotEntityLookupResult.NotFound("missing")
        }
        val build: suspend (com.maodouchat.server.plugins.BotEntityReadContext, Any) -> BotEntityPayloadResult = { _, _ ->
            BotEntityPayloadResult.Ok(buildJsonObject {})
        }
        assertFailsWith<IllegalArgumentException> {
            BotEntityReadSpec("/api/other/getChat", null, "err", { null }, resolveEntity = resolve, authorizeAndBuild = build)
        }
        assertFailsWith<IllegalArgumentException> {
            BotEntityReadSpec("/api/bot/getChat", "   ", "err", { null }, resolveEntity = resolve, authorizeAndBuild = build)
        }
        assertFailsWith<IllegalArgumentException> {
            BotEntityReadSpec("/api/bot/getChat", null, "   ", { null }, resolveEntity = resolve, authorizeAndBuild = build)
        }
        val first = BotEntityReadSpec("/api/bot/getFile", "getFile", "err", { null }, resolveEntity = resolve, authorizeAndBuild = build)
        assertFailsWith<IllegalArgumentException> {
            validateBotEntityReadSpecs(listOf(first, first.copy(command = "other")))
        }
        assertFailsWith<IllegalArgumentException> {
            validateBotEntityReadSpecs(listOf(first, first.copy(path = "/api/bot/other")))
        }
    }

    @Test
    fun `registration rejects missing entity repositories`() = testApplication {
        val limiter = BoundedRateLimiter()
        val participants = ConversationParticipantRepository()
        application {
            routing {
                assertFailsWith<IllegalArgumentException> {
                    configureBotEntityReadTableRoutes(
                        specs = BOT_ENTITY_READ_TABLE.filter { it.path == "/api/bot/getChat" },
                        conversationParticipantRepo = participants,
                        botSendRateLimiter = limiter,
                    )
                }
                assertFailsWith<IllegalArgumentException> {
                    configureBotEntityReadTableRoutes(
                        specs = BOT_ENTITY_READ_TABLE.filter { it.path == "/api/bot/getFile" },
                        conversationParticipantRepo = participants,
                        botSendRateLimiter = limiter,
                    )
                }
            }
        }
    }

    @Test
    fun `legacy files are removed and table file exists`() {
        val root = locatePluginsRoot()
        assertTrue(!File(root, "bot/routes/BotCoreChatRoutes.kt").exists())
        assertTrue(!File(root, "bot/routes/BotMediaDocumentReadRoutes.kt").exists())
        assertTrue(File(root, "bot/table/BotEntityReadTable.kt").isFile)
    }
}
