package com.maodouchat.server

import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.installAiSettingsRoutes
import com.maodouchat.server.plugins.configureRouting
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.createDefaultUsers
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.application.Application
import io.ktor.server.testing.testApplication
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.sql.Database

/**
 * 设备 A 改 AI 设置 → 设备 B 用同一账号读到同一份值。
 *
 * 同一账号登录两次拿到两个独立 access token，模拟两台设备；设置只含
 * 非敏感项（模型名 / 温度 / 系统提示词），API key 与 baseUrl 永不入服务端。
 */
class AiSettingsRouteTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun Application.moduleUnderTest() {
        System.setProperty(
            "DATABASE_URL",
            "jdbc:h2:mem:ai-settings-${AtomicInteger().incrementAndGet()}-${kotlin.random.Random.nextInt(1_000_000)};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        )
        System.setProperty("DATABASE_DRIVER", "org.h2.Driver")
        System.setProperty("JWT_SECRET", "test-secret-12345678901234567890")
        Database.connect(System.getProperty("DATABASE_URL"), driver = "org.h2.Driver")
        com.maodouchat.server.db.initDatabase()
        val userRepo = UserRepository()
        userRepo.createDefaultUsers()
        configureAuthentication()
        configureSerialization()
        configureStatusPages()
        configureRouting(userRepo, PostRepository())
        installAiSettingsRoutes()
    }

    private suspend fun io.ktor.client.HttpClient.login(email: String): String {
        val response = post("/api/auth/login") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"$email","password":"password123"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        return json.parseToJsonElement(response.bodyAsText()).jsonObject["token"]!!.jsonPrimitive.content
    }

    @Test
    fun `settings written on device A are visible on device B for the same account`() = testApplication {
        application { moduleUnderTest() }
        val deviceA = client.login("alex@example.com")
        val deviceB = client.login("alex@example.com")

        val put = client.put("/api/ai/settings") {
            header(HttpHeaders.Authorization, "Bearer $deviceA")
            contentType(ContentType.Application.Json)
            setBody(
                """{"model":" gpt-4.1-mini ","temperature":0.4,"topP":0.9,"maxTokens":2048,"systemPrompt":"  回答简洁  "}"""
            )
        }
        assertEquals(HttpStatusCode.OK, put.status, put.bodyAsText())
        val written = json.parseToJsonElement(put.bodyAsText()).jsonObject
        assertEquals("gpt-4.1-mini", written["model"]!!.jsonPrimitive.content)
        assertEquals("回答简洁", written["systemPrompt"]!!.jsonPrimitive.content)
        assertTrue(written["updatedAt"]!!.jsonPrimitive.content.toLong() > 0)

        val read = client.get("/api/ai/settings") {
            header(HttpHeaders.Authorization, "Bearer $deviceB")
        }
        assertEquals(HttpStatusCode.OK, read.status, read.bodyAsText())
        val seen = json.parseToJsonElement(read.bodyAsText()).jsonObject
        assertEquals("gpt-4.1-mini", seen["model"]!!.jsonPrimitive.content)
        assertEquals(0.4, seen["temperature"]!!.jsonPrimitive.content.toDouble())
        assertEquals(0.9, seen["topP"]!!.jsonPrimitive.content.toDouble())
        assertEquals(2048, seen["maxTokens"]!!.jsonPrimitive.content.toInt())
        assertEquals("回答简洁", seen["systemPrompt"]!!.jsonPrimitive.content)
        assertEquals(written["updatedAt"], seen["updatedAt"])
    }

    @Test
    fun `settings are account scoped and anonymous reads are rejected`() = testApplication {
        application { moduleUnderTest() }
        val alex = client.login("alex@example.com")
        val alice = client.login("alice@example.com")

        val put = client.put("/api/ai/settings") {
            header(HttpHeaders.Authorization, "Bearer $alex")
            contentType(ContentType.Application.Json)
            setBody("""{"model":"alex-model","temperature":0.2,"systemPrompt":"alex only"}""")
        }
        assertEquals(HttpStatusCode.OK, put.status, put.bodyAsText())

        val anonymous = client.get("/api/ai/settings")
        assertEquals(HttpStatusCode.Unauthorized, anonymous.status, anonymous.bodyAsText())

        val other = client.get("/api/ai/settings") {
            header(HttpHeaders.Authorization, "Bearer $alice")
        }
        assertEquals(HttpStatusCode.OK, other.status, other.bodyAsText())
        val seen = json.parseToJsonElement(other.bodyAsText()).jsonObject
        // 默认值可能被序列化配置省略；缺字段等价于默认空串。
        assertEquals("", seen["model"]?.jsonPrimitive?.content.orEmpty())
        assertEquals("", seen["systemPrompt"]?.jsonPrimitive?.content.orEmpty())
    }

    @Test
    fun `out of range sampling values are clamped and blank model is rejected`() = testApplication {
        application { moduleUnderTest() }
        val token = client.login("alex@example.com")

        val blank = client.put("/api/ai/settings") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody("""{"model":"   "}""")
        }
        assertEquals(HttpStatusCode.BadRequest, blank.status, blank.bodyAsText())

        val clamped = client.put("/api/ai/settings") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody("""{"model":"m","temperature":9.5,"topP":-2,"maxTokens":1,"systemPrompt":"${"x".repeat(5000)}"}""")
        }
        assertEquals(HttpStatusCode.OK, clamped.status, clamped.bodyAsText())
        val body: JsonObject = json.parseToJsonElement(clamped.bodyAsText()).jsonObject
        assertEquals(2.0, body["temperature"]!!.jsonPrimitive.content.toDouble())
        assertEquals(0.0, body["topP"]!!.jsonPrimitive.content.toDouble())
        assertEquals(16, body["maxTokens"]!!.jsonPrimitive.content.toInt())
        assertEquals(4000, body["systemPrompt"]!!.jsonPrimitive.content.length)
    }
}
