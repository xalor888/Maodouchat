package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_MANAGEMENT_TABLE
import com.maodouchat.server.plugins.BotManagementLimiterKind
import com.maodouchat.server.plugins.BotManagementRateLimitSpec
import com.maodouchat.server.plugins.BotManagementSpec
import com.maodouchat.server.plugins.BoundedRateLimiter
import com.maodouchat.server.plugins.configureBotManagementTableRoutes
import com.maodouchat.server.plugins.validateBotManagementSpecs
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.UserRepository
import io.ktor.http.HttpMethod
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BotManagementTableTest {

    private data class ExpectedManagementSpec(
        val method: HttpMethod,
        val path: String,
        val command: String,
        val checkMaintenance: Boolean,
        val checkBotsAllowedBeforeAuth: Boolean,
        val checkSuspended: Boolean,
        val rateLimit: BotManagementRateLimitSpec?,
        val missingBotIdError: String?,
        val requiresLifecycleDeps: Boolean,
    )

    private val expectedSpecs = listOf(
        ExpectedManagementSpec(
            method = HttpMethod.Get,
            path = "/api/bots",
            command = "listBots",
            checkMaintenance = false,
            checkBotsAllowedBeforeAuth = false,
            checkSuspended = false,
            rateLimit = null,
            missingBotIdError = null,
            requiresLifecycleDeps = false,
        ),
        ExpectedManagementSpec(
            method = HttpMethod.Post,
            path = "/api/bots",
            command = "createBot",
            checkMaintenance = true,
            checkBotsAllowedBeforeAuth = true,
            checkSuspended = true,
            rateLimit = BotManagementRateLimitSpec(
                limiterKind = BotManagementLimiterKind.CREATE,
                maxPerMinute = 5,
                error = "创建机器人太频繁，请稍后再试",
            ),
            missingBotIdError = null,
            requiresLifecycleDeps = false,
        ),
        ExpectedManagementSpec(
            method = HttpMethod.Delete,
            path = "/api/bots/{botId}",
            command = "deleteBot",
            checkMaintenance = true,
            checkBotsAllowedBeforeAuth = false,
            checkSuspended = true,
            rateLimit = null,
            missingBotIdError = "missing botId",
            requiresLifecycleDeps = true,
        ),
        ExpectedManagementSpec(
            method = HttpMethod.Post,
            path = "/api/bots/{botId}/token",
            command = "regenerateToken",
            checkMaintenance = true,
            checkBotsAllowedBeforeAuth = false,
            checkSuspended = true,
            rateLimit = BotManagementRateLimitSpec(
                limiterKind = BotManagementLimiterKind.TOKEN,
                maxPerMinute = 10,
                error = "操作太频繁，请稍后再试",
            ),
            missingBotIdError = "missing botId",
            requiresLifecycleDeps = false,
        ),
        ExpectedManagementSpec(
            method = HttpMethod.Put,
            path = "/api/bots/{botId}/webhook",
            command = "setWebhook",
            checkMaintenance = true,
            checkBotsAllowedBeforeAuth = false,
            checkSuspended = true,
            rateLimit = null,
            missingBotIdError = "missing botId",
            requiresLifecycleDeps = false,
        ),
        ExpectedManagementSpec(
            method = HttpMethod.Put,
            path = "/api/bots/{botId}/webapp-url",
            command = "setWebAppUrl",
            checkMaintenance = true,
            checkBotsAllowedBeforeAuth = false,
            checkSuspended = true,
            rateLimit = null,
            missingBotIdError = "missing botId",
            requiresLifecycleDeps = false,
        ),
        ExpectedManagementSpec(
            method = HttpMethod.Put,
            path = "/api/bots/{botId}/enabled",
            command = "setEnabled",
            checkMaintenance = true,
            checkBotsAllowedBeforeAuth = false,
            checkSuspended = true,
            rateLimit = null,
            missingBotIdError = "missing botId",
            requiresLifecycleDeps = false,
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
    fun `table matches exact method path command guards and rate limits`() {
        assertEquals(expectedSpecs.size, BOT_MANAGEMENT_TABLE.size)
        expectedSpecs.zip(BOT_MANAGEMENT_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.method, actual.method)
            assertEquals(expected.path, actual.path)
            assertEquals(expected.command, actual.command)
            assertEquals(expected.checkMaintenance, actual.checkMaintenance)
            assertEquals(expected.checkBotsAllowedBeforeAuth, actual.checkBotsAllowedBeforeAuth)
            assertEquals(expected.checkSuspended, actual.checkSuspended)
            assertEquals(expected.rateLimit, actual.rateLimit)
            assertEquals(expected.missingBotIdError, actual.missingBotIdError)
            assertEquals(expected.requiresLifecycleDeps, actual.requiresLifecycleDeps)
        }
    }

    @Test
    fun `spec init rejects invalid paths commands errors and rate limits`() {
        assertFailsWith<IllegalArgumentException> {
            BotManagementSpec(HttpMethod.Get, "/api/other", "badPath") {}
        }
        assertFailsWith<IllegalArgumentException> {
            BotManagementSpec(HttpMethod.Get, "/api/bots/", "trailingSlash") {}
        }
        assertFailsWith<IllegalArgumentException> {
            BotManagementSpec(HttpMethod.Get, "/api/bots", " ") {}
        }
        assertFailsWith<IllegalArgumentException> {
            BotManagementSpec(HttpMethod.Put, "/api/bots/{botId}/enabled", "blankErr", missingBotIdError = " ") {}
        }
        assertFailsWith<IllegalArgumentException> {
            BotManagementRateLimitSpec(BotManagementLimiterKind.CREATE, 0, "too many")
        }
        assertFailsWith<IllegalArgumentException> {
            BotManagementRateLimitSpec(BotManagementLimiterKind.TOKEN, 5, " ")
        }
    }

    @Test
    fun `validateBotManagementSpecs rejects duplicate endpoint or command`() {
        val first = BOT_MANAGEMENT_TABLE.first()
        assertFailsWith<IllegalArgumentException> {
            validateBotManagementSpecs(listOf(first, first.copy(command = "otherCommand")))
        }
        assertFailsWith<IllegalArgumentException> {
            validateBotManagementSpecs(listOf(first, first.copy(path = "/api/bots/other")))
        }
    }

    @Test
    fun `registrar fails fast when required dependencies are missing`() {
        val userRepo = UserRepository()
        val participantRepo = ConversationParticipantRepository()
        val rateLimiter = BoundedRateLimiter()
        val json = Json { ignoreUnknownKeys = true }
        val byCommand = BOT_MANAGEMENT_TABLE.associateBy(BotManagementSpec::command)

        assertFailsWith<IllegalArgumentException> {
            testApplication {
                routing {
                    configureBotManagementTableRoutes(
                        specs = listOf(requireNotNull(byCommand["createBot"])),
                        userRepo = userRepo,
                    )
                }
                startApplication()
            }
        }
        assertFailsWith<IllegalArgumentException> {
            testApplication {
                routing {
                    configureBotManagementTableRoutes(
                        specs = listOf(requireNotNull(byCommand["regenerateToken"])),
                        userRepo = userRepo,
                    )
                }
                startApplication()
            }
        }
        assertFailsWith<IllegalArgumentException> {
            testApplication {
                routing {
                    configureBotManagementTableRoutes(
                        specs = listOf(requireNotNull(byCommand["deleteBot"])),
                        userRepo = userRepo,
                        json = json,
                    )
                }
                startApplication()
            }
        }
        assertFailsWith<IllegalArgumentException> {
            testApplication {
                routing {
                    configureBotManagementTableRoutes(
                        specs = listOf(requireNotNull(byCommand["deleteBot"])),
                        userRepo = userRepo,
                        conversationParticipantRepo = participantRepo,
                    )
                }
                startApplication()
            }
        }
        assertFailsWith<IllegalArgumentException> {
            testApplication {
                routing {
                    configureBotManagementTableRoutes(
                        specs = listOf(
                            requireNotNull(byCommand["createBot"]),
                            requireNotNull(byCommand["createBot"]),
                        ),
                        userRepo = userRepo,
                        botCreateRateLimiter = rateLimiter,
                    )
                }
                startApplication()
            }
        }
    }

    @Test
    fun `consolidated route files are removed and BotManagementRouting wires table directly`() {
        val root = locatePluginsRoot()
        listOf(
            "bot/routes/BotManagementLifecycleRoutes.kt",
            "bot/routes/BotManagementSettingsRoutes.kt",
            "bot/routes/BotChatActionWriteRoutes.kt",
            "bot/routes/BotChatInviteLinkRoutes.kt",
            "bot/routes/BotGeoMiscRoutes.kt",
            "bot/routes/BotHintSpecRoutes.kt",
            "bot/routes/BotInteractionDeliveryRoutes.kt",
            "bot/routes/BotMediaAudioDocRoutes.kt",
            "bot/routes/BotMediaGroupRoutes.kt",
            "bot/routes/BotMediaProfileRoutes.kt",
            "bot/routes/BotMediaSendRoutes.kt",
            "bot/routes/BotMemberRestrictRoutes.kt",
            "bot/routes/BotMessageForwardRoutes.kt",
            "bot/routes/BotPresentationCardsDataRoutes.kt",
            "bot/routes/BotPresentationCardsRichRoutes.kt",
            "bot/routes/BotPresentationCardsSimpleRoutes.kt",
            "bot/routes/BotPresentationHintCardsRoutes.kt",
            "bot/routes/BotPresentationHintSafetyRoutes.kt",
            "bot/routes/BotPresentationStatusPushRoutes.kt",
            "bot/routes/BotPresentationStatusQueryRoutes.kt",
            "bot/routes/BotRuntimeFlagProjectionRoutes.kt",
        ).forEach { rel ->
            assertFalse(File(root, rel).exists(), "$rel must be removed after consolidation")
        }
        assertTrue(File(root, "bot/table/BotManagementTable.kt").isFile)
        assertTrue(File(root, "bot/table/BotRuntimeFlagTable.kt").isFile)
        val routing = File(root, "bot/assembly/BotManagementRouting.kt").readText()
        assertTrue("configureBotManagementTableRoutes(" in routing)
        assertTrue("specs = BOT_MANAGEMENT_TABLE" in routing)
        assertFalse("configureBotManagementLifecycleRoutes(" in routing)
        assertFalse("configureBotManagementSettingsRoutes(" in routing)
    }
}
