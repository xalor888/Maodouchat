package com.maodouchat.server

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.maodouchat.server.db.AiAuditLogs
import com.maodouchat.server.db.SystemSettings
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.repository.AiRepository
import com.maodouchat.server.repository.Evaluation
import com.maodouchat.server.repository.ModerationRuleRepository
import com.maodouchat.server.repository.listAuditLogsForAdmin
import com.maodouchat.server.service.AiGatewayService
import com.maodouchat.server.service.ModerationEngine
import com.maodouchat.server.service.RuntimeConfigService
import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import kotlinx.coroutines.runBlocking
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import java.net.InetSocketAddress
import java.sql.DriverManager
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * AI 内容审核审计必须落到真实用户外键上，管理员能看到 MODERATE_CONTENT 用量；
 * 审计写入失败也必须留下带上下文的 WARN，不能静默。
 *
 * H2 无法复现 `ai_audit_logs.user_id -> users.id` 的严格外键行为，因此使用独立 PG schema。
 */
@Tag("postgres")
class PostgresAiModerationAuditTest {

    private companion object {
        const val USER_ID = "u_ai_audit"
        const val MODEL = "gpt-audit-test"
        const val AUDIT_LOGGER = "com.maodouchat.server.repository.AiRepository"

        val UPSTREAM_BODY: String = buildJsonObject {
            putJsonArray("choices") {
                addJsonObject {
                    putJsonObject("message") {
                        put("content", """{"verdict":"ALLOW","category":"ok","reason":""}""")
                    }
                }
            }
            putJsonObject("usage") {
                put("prompt_tokens", 12)
                put("completion_tokens", 4)
            }
        }.toString()
    }

    private val auditLog = LoggerFactory.getLogger(AUDIT_LOGGER) as Logger
    private val appender = ListAppender<ILoggingEvent>()
    private var previousLevel: Level? = null

    @BeforeTest
    fun attachAppender() {
        appender.start()
        auditLog.addAppender(appender)
        previousLevel = auditLog.level
        auditLog.level = Level.WARN
    }

    @AfterTest
    fun detachAppender() {
        auditLog.detachAppender(appender)
        appender.stop()
        auditLog.level = previousLevel
    }

    private data class ScopedDatabase(val baseUrl: String, val scopedUrl: String, val schema: String)

    private fun newScopedSchema(): ScopedDatabase {
        val baseUrl = System.getenv("POSTGRES_TEST_DATABASE_URL")
            ?.takeIf(String::isNotBlank)
            ?: error("POSTGRES_TEST_DATABASE_URL is required for postgresIntegrationTest")
        require(baseUrl.startsWith("jdbc:postgresql://")) { "PostgreSQL integration URL required" }
        val schema = "maodou_ai_audit_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        DriverManager.getConnection(baseUrl).use { connection ->
            connection.createStatement().use { it.execute("CREATE SCHEMA \"$schema\"") }
        }
        val scopedUrl = baseUrl + if ('?' in baseUrl) "&currentSchema=$schema" else "?currentSchema=$schema"
        Database.connect(scopedUrl, driver = "org.postgresql.Driver")
        initDatabase()
        transaction {
            Users.insert {
                it[id] = USER_ID
                it[name] = "AI Audit User"
                it[email] = "ai-audit@example.test"
                it[passwordHash] = "test-hash"
            }
            SystemSettings.insert {
                it[key] = RuntimeConfigService.KEY_AI_CONTENT_MODERATION_ENABLED
                it[value] = "true"
                it[updatedAt] = System.currentTimeMillis()
                it[updatedBy] = "test"
            }
        }
        RuntimeConfigService.invalidate()
        return ScopedDatabase(baseUrl, scopedUrl, schema)
    }

    private fun <T> withUpstream(testBlock: (AiGatewayService) -> T): T {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/chat/completions") { exchange ->
            exchange.requestBody.close()
            val bytes = UPSTREAM_BODY.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val client = HttpClient(CIO) {
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true; explicitNulls = false })
            }
        }
        val gateway = AiGatewayService(
            client = client,
            apiKeyProvider = { "test-key" },
            baseUrlProvider = { "http://127.0.0.1:${server.address.port}" },
            modelProvider = { MODEL },
            auditRepository = AiRepository(),
        )
        return try {
            testBlock(gateway)
        } finally {
            client.close()
            server.stop(0)
        }
    }

    private fun moderate(gateway: AiGatewayService) = runBlocking {
        ModerationEngine.combine(
            userId = USER_ID,
            source = "POST",
            content = "hello from the AI audit integration test",
            keyword = Evaluation(blocked = false),
            gateway = gateway,
            rules = ModerationRuleRepository(),
        )
    }

    private fun dropSchema(database: ScopedDatabase) {
        try {
            DriverManager.getConnection(database.baseUrl).use { connection ->
                connection.createStatement()
                    .use { it.execute("DROP SCHEMA IF EXISTS \"${database.schema}\" CASCADE") }
            }
        } catch (_: Exception) {
            // 清库是 best-effort，不能让清理失败覆盖测试结论。
        }
    }

    @Test
    fun `successful moderation writes an audit row with the real user id`() = runBlocking {
        val database = newScopedSchema()
        try {
            withUpstream { gateway ->
                val evaluation = moderate(gateway)
                assertFalse(evaluation.blocked, "ALLOW 判定不应拦截内容")
            }

            transaction {
                val rows = AiAuditLogs.selectAll()
                    .where { AiAuditLogs.feature eq "MODERATE_CONTENT" }
                    .toList()
                assertEquals(1, rows.size, "一次成功的审核调用必须写一条 MODERATE_CONTENT 审计")
                assertEquals(USER_ID, rows.single()[AiAuditLogs.userId], "审计必须写真实用户 ID，而不是 moderation")
                assertEquals(MODEL, rows.single()[AiAuditLogs.model])
                assertEquals("ok", rows.single()[AiAuditLogs.status])
            }

            val adminRows = AiRepository().listAuditLogsForAdmin(
                limit = 10,
                offset = 0,
                featureFilter = "MODERATE_CONTENT",
                userFilter = null,
            )
            assertEquals(1, adminRows.size, "管理员 AI 用量查询必须能看到这条审核记录")
            assertEquals(USER_ID, adminRows.single().userId)
        } finally {
            dropSchema(database)
        }
    }

    @Test
    fun `failed audit write logs a warn with feature and model context`() {
        val database = newScopedSchema()
        try {
            DriverManager.getConnection(database.scopedUrl).use { connection ->
                connection.createStatement().use { it.execute("DROP TABLE ai_audit_logs") }
            }

            withUpstream { gateway ->
                val evaluation = moderate(gateway)
                assertFalse(evaluation.blocked, "审计写失败必须保持 best-effort，不影响审核结果")
            }

            val warns = appender.list
                .filter { it.level == Level.WARN }
                .joinToString("\n") { it.formattedMessage }
            assertTrue(warns.contains("feature=MODERATE_CONTENT"), "审计失败 WARN 必须带 feature 上下文：$warns")
            assertTrue(warns.contains("model=$MODEL"), "审计失败 WARN 必须带 model 上下文：$warns")
            assertTrue(warns.contains("userId=$USER_ID"), "审计失败 WARN 必须带 userId 上下文：$warns")
        } finally {
            dropSchema(database)
        }
    }
}
