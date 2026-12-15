package com.maodouchat.server

import at.favre.lib.crypto.bcrypt.BCrypt
import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureRouting
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.service.AiGateway
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.application.Application
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.Tag
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * P1-SRV-05 缺口2：开发者登录安全。
 *
 * 1. 2FA 预言机：非白名单账号在白名单检查之前返回 requiresTotp，攻击者用正确密码
 *    + 错误 TOTP 即可枚举哪些账号开了 TOTP。修复后非白名单账号统一 403。
 * 2. 无 LoginAttemptGate：开发者登录此前仅 IP+账号限流，无单账号失败锁定。
 *    修复后接入与普通登录同一口径的 LoginAttemptGate。
 *
 * 必须在真实 PostgreSQL 上验证：登录路径走 `loginWithFactors` 的 DB 事务与
 * `forUpdate` 锁，H2 无法保证与生产一致的行锁/事务语义。
 */
@Tag("postgres")
class PostgresDeveloperLoginSecurityTest {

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
        val schema = "maodou_devlogin_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        DriverManager.getConnection(baseUrl).use { connection ->
            connection.createStatement().use { it.execute("CREATE SCHEMA \"$schema\"") }
        }
        return baseUrl + (if ('?' in baseUrl) "&" else "?") + "currentSchema=$schema"
    }

    private fun connect(url: String): Database =
        Database.connect(url, driver = "org.postgresql.Driver")

    private fun passwordHash(password: String): String =
        BCrypt.withDefaults().hashToString(4, password.toCharArray())

    private fun insertUser(id: String, email: String, password: String, totpEnabled: Boolean, totpSecret: String?) =
        transaction {
            Users.insert {
                it[Users.id] = id
                it[Users.name] = id
                it[Users.email] = email
                it[passwordHash] = passwordHash(password)
                it[Users.status] = "在线"
                it[Users.totpEnabled] = totpEnabled
                it[Users.totpSecret] = totpSecret
            }
        }

    private class FakeAiGateway : AiGateway {
        override val model: String = "test-model"
    }

    private data class SeedUser(
        val id: String,
        val email: String,
        val password: String,
        val totpEnabled: Boolean,
        val totpSecret: String?,
    )

    private fun Application.moduleUnderTest(developerUserIds: String, seedUsers: List<SeedUser> = emptyList()) {
        System.setProperty("DEVELOPER_USER_IDS", developerUserIds)
        System.setProperty("JWT_SECRET", "test-secret-12345678901234567890")
        System.setProperty("AUTH_RATE_LIMIT_PER_MINUTE", "1000")
        connect(ServerConfig.databaseUrl)
        initDatabase()
        val userRepo = UserRepository()
        seedUsers.forEach { seed ->
            insertUser(seed.id, seed.email, seed.password, seed.totpEnabled, seed.totpSecret)
        }
        configureAuthentication()
        configureSerialization()
        configureStatusPages()
        configureRouting(userRepo, PostRepository(), FakeAiGateway())
    }

    private fun devLoginBody(email: String, password: String, totpCode: String? = null): String =
        if (totpCode != null) {
            """{"email":"$email","password":"$password","totpCode":"$totpCode"}"""
        } else {
            """{"email":"$email","password":"$password"}"""
        }

    @Test
    fun `non-developer account with TOTP does not leak TOTP status via requiresTotp`() = testApplication {
        val url = newScopedDatabaseUrl()
        System.setProperty("DATABASE_URL", url)
        System.setProperty("DATABASE_DRIVER", "org.postgresql.Driver")
        // 白名单为空：所有账号都不是开发者
        application {
            moduleUnderTest(
                developerUserIds = "",
                seedUsers = listOf(
                    SeedUser("u_totp", "devlogin-totp@example.test", "correct-horse", totpEnabled = true, totpSecret = "JBSWY3DPEHPK3PXP")
                )
            )
        }

        // 正确密码 + 无 TOTP code：修复前返回 200 requiresTotp=true（预言机），
        // 修复后应返回 403（非白名单统一拒绝，不泄露 TOTP 是否开启）
        val resp = client.post("/api/developer-account/login") {
            contentType(ContentType.Application.Json)
            setBody(devLoginBody("devlogin-totp@example.test", "correct-horse"))
        }
        assertEquals(HttpStatusCode.Forbidden, resp.status, resp.bodyAsText())
    }

    @Test
    fun `developer login locks account after repeated failures`() = testApplication {
        val url = newScopedDatabaseUrl()
        System.setProperty("DATABASE_URL", url)
        System.setProperty("DATABASE_DRIVER", "org.postgresql.Driver")
        application {
            moduleUnderTest(
                developerUserIds = "dev-user-1",
                seedUsers = listOf(
                    SeedUser("dev-user-1", "devlogin-lock@example.test", "correct-horse", totpEnabled = false, totpSecret = null)
                )
            )
        }

        // 5 次错误密码 → 401
        repeat(5) {
            val resp = client.post("/api/developer-account/login") {
                contentType(ContentType.Application.Json)
                setBody(devLoginBody("devlogin-lock@example.test", "wrong-pass"))
            }
            assertEquals(HttpStatusCode.Unauthorized, resp.status, resp.bodyAsText())
        }
        // 第 6 次：已锁定 → 429 + ACCOUNT_LOCKED（即使密码正确）
        val locked = client.post("/api/developer-account/login") {
            contentType(ContentType.Application.Json)
            setBody(devLoginBody("devlogin-lock@example.test", "correct-horse"))
        }
        assertEquals(HttpStatusCode.TooManyRequests, locked.status, locked.bodyAsText())
        assertTrue(locked.bodyAsText().contains("ACCOUNT_LOCKED"), locked.bodyAsText())
    }

    @Test
    fun `developer with valid credentials still logs in successfully`() = testApplication {
        val url = newScopedDatabaseUrl()
        System.setProperty("DATABASE_URL", url)
        System.setProperty("DATABASE_DRIVER", "org.postgresql.Driver")
        application {
            moduleUnderTest(
                developerUserIds = "dev-user-ok",
                seedUsers = listOf(
                    SeedUser("dev-user-ok", "devlogin-ok@example.test", "correct-horse", totpEnabled = false, totpSecret = null)
                )
            )
        }

        val resp = client.post("/api/developer-account/login") {
            contentType(ContentType.Application.Json)
            setBody(devLoginBody("devlogin-ok@example.test", "correct-horse"))
        }
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        val body = json.parseToJsonElement(resp.bodyAsText()) as JsonObject
        assertEquals("dev-user-ok", body["userId"]!!.jsonPrimitive.content)
        // requiresTotp 默认 false，服务端 Json 若 encodeDefaults=false 则不输出该字段
        assertEquals(false, (body["requiresTotp"]?.jsonPrimitive?.content ?: "false").toBoolean())
    }
}
