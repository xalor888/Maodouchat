package com.maodouchat.server

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureRouting
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.service.AiGateway
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.application.Application
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.sql.Database
import org.junit.jupiter.api.Tag
import java.sql.DriverManager
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * P1-SRV-05 缺口3：改密/删号/设备重置的账号级低阈值频控。
 *
 * 此前三处敏感校验无任何 per-account 频控——持有有效会话的攻击者可对当前账号
 * 反复尝试原密码/验证码。修复后接入 [com.maodouchat.server.service.AccountSecurityActionGate]：
 * 3 次失败锁定、超限返回统一 429 ACCOUNT_ACTION_LOCKED，不泄露具体哪一步被限。
 *
 * 必须在真实 PostgreSQL 上验证：三个端点分别走 Users 事务、账号注销级联与
 * SignalKeys 设备注册表，H2 无法保证与生产一致的事务/外键行为。
 */
@Tag("postgres")
class PostgresAccountSecurityActionRateLimitTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun postgresBaseUrl(): String {
        val baseUrl = System.getenv("POSTGRES_TEST_DATABASE_URL")
            ?.takeIf(String::isNotBlank)
            ?: error("POSTGRES_TEST_DATABASE_URL is required for postgresIntegrationTest")
        require(baseUrl.startsWith("jdbc:postgresql://")) { "PostgreSQL integration URL required" }
        return baseUrl
    }

    private fun newScopedDatabaseUrl(): String {
        val baseUrl = postgresBaseUrl()
        val schema = "maodou_secaction_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        DriverManager.getConnection(baseUrl).use { connection ->
            connection.createStatement().use { it.execute("CREATE SCHEMA \"$schema\"") }
        }
        return baseUrl + (if ('?' in baseUrl) "&" else "?") + "currentSchema=$schema"
    }

    private fun connect(url: String): Database =
        Database.connect(url, driver = "org.postgresql.Driver")

    private class FakeAiGateway : AiGateway {
        override val model: String = "test-model"
    }

    private fun Application.moduleUnderTest() {
        System.setProperty("JWT_SECRET", "test-secret-12345678901234567890")
        System.setProperty("AUTH_RATE_LIMIT_PER_MINUTE", "1000")
        connect(ServerConfig.databaseUrl)
        initDatabase()
        configureAuthentication()
        configureSerialization()
        configureStatusPages()
        configureRouting(UserRepository(), PostRepository(), FakeAiGateway())
    }

    private suspend fun ApplicationTestBuilder.registerAndLogin(): String {
        val email = "secaction-${System.nanoTime()}@example.test"
        val resp = client.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Sec Action","email":"$email","password":"password123"}""")
        }
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        val body = json.parseToJsonElement(resp.bodyAsText()) as JsonObject
        return body["token"]!!.jsonPrimitive.content
    }

    private suspend fun HttpClient.changePasswordWrong(token: String) =
        post("/api/users/change-password") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody("""{"oldPassword":"wrong-old-password","newPassword":"new-password-123"}""")
        }

    private suspend fun HttpClient.deleteAccountWrong(token: String) =
        delete("/api/users/me") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody("""{"password":"wrong-current-password"}""")
        }

    private suspend fun HttpClient.resetDeviceWrong(token: String) =
        post("/api/keys/devices/reset") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody("""{"password":"wrong-current-password"}""")
        }

    private suspend fun HttpClient.assertLockedAfterThreeFailures(
        token: String,
        attempt: suspend (HttpClient, String) -> io.ktor.client.statement.HttpResponse,
    ) {
        repeat(3) {
            val resp = attempt(this, token)
            assertEquals(HttpStatusCode.Forbidden, resp.status, resp.bodyAsText())
        }
        // 第 4 次：已锁定 → 统一 429（不泄露具体哪一步被限）
        val locked = attempt(this, token)
        assertEquals(HttpStatusCode.TooManyRequests, locked.status, locked.bodyAsText())
        assertTrue(locked.bodyAsText().contains("ACCOUNT_ACTION_LOCKED"), locked.bodyAsText())
    }

    @Test
    fun `change password is rate limited per account after three failures`() = testApplication {
        System.setProperty("DATABASE_URL", newScopedDatabaseUrl())
        System.setProperty("DATABASE_DRIVER", "org.postgresql.Driver")
        application { moduleUnderTest() }
        val token = registerAndLogin()
        client.assertLockedAfterThreeFailures(token) { http, t -> http.changePasswordWrong(t) }
    }

    @Test
    fun `delete account is rate limited per account after three failures`() = testApplication {
        System.setProperty("DATABASE_URL", newScopedDatabaseUrl())
        System.setProperty("DATABASE_DRIVER", "org.postgresql.Driver")
        application { moduleUnderTest() }
        val token = registerAndLogin()
        client.assertLockedAfterThreeFailures(token) { http, t -> http.deleteAccountWrong(t) }
    }

    @Test
    fun `device reset is rate limited per account after three failures`() = testApplication {
        System.setProperty("DATABASE_URL", newScopedDatabaseUrl())
        System.setProperty("DATABASE_DRIVER", "org.postgresql.Driver")
        application { moduleUnderTest() }
        val token = registerAndLogin()
        client.assertLockedAfterThreeFailures(token) { http, t -> http.resetDeviceWrong(t) }
    }
}
