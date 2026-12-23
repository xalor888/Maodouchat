package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_WEBHOOK_TABLE
import com.maodouchat.server.plugins.bot.parse.BotSetWebhookFields
import com.maodouchat.server.plugins.bot.parse.BotSetWebhookFieldsResult
import com.maodouchat.server.plugins.BotWebhookSpec
import com.maodouchat.server.plugins.BotWebhookUrlResolution
import com.maodouchat.server.plugins.BoundedRateLimiter
import com.maodouchat.server.plugins.configureBotWebhookTableRoutes
import com.maodouchat.server.plugins.bot.parse.parseBotSetWebhookFields
import com.maodouchat.server.plugins.validateBotWebhookSpecs
import com.maodouchat.server.repository.BotDto
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.isAllowedWebhookUrl
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Batch 40：`BOT_WEBHOOK_TABLE`（2 条 Webhook 写 POST 路由）契约、校验、URL 分支与装配单测。 */
class BotWebhookTableTest {

    private data class ExpectedSpec(
        val path: String,
        val command: String,
        val readsBody: Boolean,
    )

    private val expectedSpecs = listOf(
        ExpectedSpec(path = "/api/bot/setWebhook", command = "setWebhook", readsBody = true),
        ExpectedSpec(path = "/api/bot/deleteWebhook", command = "deleteWebhook", readsBody = false),
    )

    private val sampleBot = BotDto(
        id = "bot_wh_write_1",
        ownerUserId = "user_1",
        name = "Webhook Bot",
        username = "webhook_bot",
        description = "Webhook write table test",
        tokenPrefix = "mdc_bot",
        webhookUrl = "https://example.com/hook",
        enabled = true,
        createdAt = 1L,
        updatedAt = 2L,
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
    fun `table contains 2 unique paths and commands aligned with api bot prefix`() {
        assertEquals(2, BOT_WEBHOOK_TABLE.size)

        val paths = BOT_WEBHOOK_TABLE.map(BotWebhookSpec::path)
        assertEquals(paths.size, paths.toSet().size, "duplicate paths in BOT_WEBHOOK_TABLE")

        val commands = BOT_WEBHOOK_TABLE.map(BotWebhookSpec::command)
        assertEquals(commands.size, commands.toSet().size, "duplicate commands in BOT_WEBHOOK_TABLE")

        BOT_WEBHOOK_TABLE.forEach { spec ->
            assertTrue(spec.path.startsWith("/api/bot/"), "expected /api/bot/ prefix for ${spec.path}")
            assertEquals("/api/bot/${spec.command}", spec.path, "path/command alignment mismatch for ${spec.path}")
        }
    }

    @Test
    fun `every spec matches exact path command and readsBody contract`() {
        assertEquals(expectedSpecs.size, BOT_WEBHOOK_TABLE.size)
        expectedSpecs.zip(BOT_WEBHOOK_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.path, actual.path)
            assertEquals(expected.command, actual.command)
            assertEquals(expected.readsBody, actual.readsBody, "readsBody mismatch for ${actual.path}")
        }

        val (first, second) = BOT_WEBHOOK_TABLE
        assertNotEquals(first.path, second.path)
        assertNotEquals(first.command, second.command)
        assertFalse("getWebhookInfo" in BOT_WEBHOOK_TABLE.map(BotWebhookSpec::command))
    }

    @Test
    fun `spec init and validateBotWebhookSpecs reject invalid or duplicate entries`() {
        val dummyResolve: suspend (com.maodouchat.server.plugins.BotWebhookContext) -> BotWebhookUrlResolution =
            { BotWebhookUrlResolution.Proceed(null) }
        val dummyResponse: (BotDto) -> String = { "" }

        assertFailsWith<IllegalArgumentException> {
            BotWebhookSpec(
                path = "/api/other/setWebhook",
                command = "setWebhook",
                readsBody = true,
                resolveUrl = dummyResolve,
                responseUrl = dummyResponse,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            BotWebhookSpec(
                path = "/api/bot/setWebhook",
                command = "   ",
                readsBody = true,
                resolveUrl = dummyResolve,
                responseUrl = dummyResponse,
            )
        }

        val first = BotWebhookSpec(
            path = "/api/bot/setWebhook",
            command = "setWebhook",
            readsBody = true,
            resolveUrl = dummyResolve,
            responseUrl = dummyResponse,
        )
        val duplicatePath = first.copy(command = "otherCommand")
        val duplicateCommand = first.copy(path = "/api/bot/otherPath")

        assertFailsWith<IllegalArgumentException> {
            validateBotWebhookSpecs(listOf(first, duplicatePath))
        }
        assertFailsWith<IllegalArgumentException> {
            validateBotWebhookSpecs(listOf(first, duplicateCommand))
        }
    }

    @Test
    fun `configureBotWebhookTableRoutes rejects duplicate specs at registration time`() {
        val rateLimiter = BoundedRateLimiter()
        val setSpec = BOT_WEBHOOK_TABLE.first { it.command == "setWebhook" }

        assertFailsWith<IllegalArgumentException> {
            testApplication {
                routing {
                    configureBotWebhookTableRoutes(
                        specs = listOf(setSpec, setSpec),
                        botSendRateLimiter = rateLimiter,
                    )
                }
                startApplication()
            }
        }
    }

    @Test
    fun `setWebhook url parsing covers missing blank null overlong valid and invalid urls`() {
        val isAllowed: (String) -> Boolean = { BotRepository.isAllowedWebhookUrl(it) }

        // 缺失 url → Ok(null)（清空 webhook，不报 400）
        assertEquals(
            BotSetWebhookFieldsResult.Ok(BotSetWebhookFields(null)),
            parseBotSetWebhookFields(buildJsonObject {}, isAllowed),
        )

        // 空字符串 / 纯空白 → 跳过白名单，原样透传 ""
        assertEquals(
            BotSetWebhookFieldsResult.Ok(BotSetWebhookFields("")),
            parseBotSetWebhookFields(buildJsonObject { put("url", "") }, isAllowed),
        )
        assertEquals(
            BotSetWebhookFieldsResult.Ok(BotSetWebhookFields("")),
            parseBotSetWebhookFields(buildJsonObject { put("url", "   ") }, isAllowed),
        )

        // 显式 JSON null → 取字面量 "null"（非空）→ 走白名单校验失败
        assertEquals(
            BotSetWebhookFieldsResult.InvalidUrl,
            parseBotSetWebhookFields(buildJsonObject { put("url", JsonNull) }, isAllowed),
        )

        // 合法 https URL（含前后空白 trim）
        assertEquals(
            BotSetWebhookFieldsResult.Ok(BotSetWebhookFields("https://example.com/webhook")),
            parseBotSetWebhookFields(buildJsonObject { put("url", "  https://example.com/webhook  ") }, isAllowed),
        )

        // 超长 URL 在白名单校验前先 take(500)
        val overlong = "https://example.com/" + "a".repeat(600)
        val overlongParsed = parseBotSetWebhookFields(buildJsonObject { put("url", overlong) }, isAllowed)
        assertEquals(
            BotSetWebhookFieldsResult.Ok(BotSetWebhookFields(overlong.take(500))),
            overlongParsed,
        )
        assertEquals(500, (overlongParsed as BotSetWebhookFieldsResult.Ok).fields.url?.length)

        // 非法 scheme、SSRF 主机、userInfo、fragment、语法错误 → InvalidUrl
        val invalidUrls = listOf(
            "http://example.com/hook",
            "ftp://example.com/hook",
            "javascript:alert(1)",
            "not a url",
            "https://localhost/hook",
            "https://127.0.0.1/hook",
            "https://169.254.169.254/latest/meta-data",
            "https://10.0.0.1/hook",
            "https://user:pass@example.com/hook",
            "https://example.com/hook#fragment",
        )
        invalidUrls.forEach { badUrl ->
            assertEquals(
                BotSetWebhookFieldsResult.InvalidUrl,
                parseBotSetWebhookFields(buildJsonObject { put("url", badUrl) }, isAllowed),
                "expected InvalidUrl for $badUrl",
            )
        }

        // 非原始类型（数组）保留原行为抛出 IllegalArgumentException
        assertFailsWith<IllegalArgumentException> {
            parseBotSetWebhookFields(buildJsonObject { put("url", buildJsonArray { add("https://example.com") }) }, isAllowed)
        }
    }

    @Test
    fun `responseUrl mapping preserves original url field semantics`() {
        val byCommand = BOT_WEBHOOK_TABLE.associateBy(BotWebhookSpec::command)
        val setSpec = byCommand.getValue("setWebhook")
        val deleteSpec = byCommand.getValue("deleteWebhook")

        assertEquals("https://example.com/hook", setSpec.responseUrl(sampleBot))
        assertEquals("", setSpec.responseUrl(sampleBot.copy(webhookUrl = null)))
        assertEquals("", deleteSpec.responseUrl(sampleBot))
        assertEquals("", deleteSpec.responseUrl(sampleBot.copy(webhookUrl = null)))
    }

    @Test
    fun `assembly delegates to BOT_WEBHOOK_TABLE without literal endpoints or duplicate getWebhookInfo`() {
        val root = locatePluginsRoot()
        assertTrue(File(root, "bot/table/BotWebhookTable.kt").isFile)

        // 批次 41：纯委托层已删除，装配直接落在 BotCoreRouting.kt
        assertFalse(File(root, "bot/assembly/BotWebhookRouting.kt").exists())
        val routing = File(root, "bot/assembly/BotCoreRouting.kt").readText()
        assertTrue("configureBotWebhookTableRoutes(" in routing)
        assertTrue("BOT_WEBHOOK_TABLE" in routing)
        assertFalse("post(\"/api/bot/setWebhook\")" in routing)
        assertFalse("post(\"/api/bot/deleteWebhook\")" in routing)
        assertFalse("get(\"/api/bot/getWebhookInfo\")" in routing)

        val readProbe = File(root, "bot/table/BotReadProbeTable.kt").readText()
        assertTrue("path = \"/api/bot/getWebhookInfo\"" in readProbe)
    }
}
