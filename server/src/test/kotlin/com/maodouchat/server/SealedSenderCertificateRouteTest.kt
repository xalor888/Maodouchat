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
import io.ktor.client.request.get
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
import org.signal.libsignal.protocol.ecc.Curve
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * P1-SRV-02 路由回归：sealed-sender 证书只能签给当前 JWT 会话绑定且 CONFIRMED 的设备。
 *
 * 修复前：端点直接信任 `?deviceId=`，越界值被 `coerceIn(1, 100_000)` 洗白，任意登录会话
 * 都能为任意设备号拿到有效证书。
 */
class SealedSenderCertificateRouteTest {

    private val json = Json { ignoreUnknownKeys = true }

    private class TestAiGateway : AiGateway {
        override val model: String = "test-model"
    }

    private fun Application.moduleUnderTest() {
        System.setProperty(
            "DATABASE_URL",
            "jdbc:h2:mem:sealed-sender-${kotlin.random.Random.nextInt(1_000_000)}-" +
                "${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1",
        )
        System.setProperty("DATABASE_DRIVER", "org.h2.Driver")
        System.setProperty("JWT_SECRET", "test-secret-12345678901234567890")
        System.setProperty("SEED_DEMO_USERS", "false")
        System.setProperty("AUTH_RATE_LIMIT_PER_MINUTE", "1000")
        Database.connect(ServerConfig.databaseUrl, driver = ServerConfig.databaseDriver)
        initDatabase()
        configureAuthentication()
        configureSerialization()
        configureStatusPages()
        configureRouting(userRepo = UserRepository(), postRepo = PostRepository(), aiGateway = TestAiGateway())
    }

    private suspend fun ApplicationTestBuilder.register(name: String, email: String): String {
        val response = client.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"$name","email":"$email","password":"password123"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        return (json.parseToJsonElement(response.bodyAsText()) as JsonObject)["token"]!!.jsonPrimitive.content
    }

    private suspend fun ApplicationTestBuilder.login(email: String): String {
        val response = client.post("/api/auth/login") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"$email","password":"password123"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        return (json.parseToJsonElement(response.bodyAsText()) as JsonObject)["token"]!!.jsonPrimitive.content
    }

    private fun keyPackage(identity: KeyPairMaterial, deviceId: Int): String {
        val signedPreKeyPair = Curve.generateKeyPair()
        val signature = Curve.calculateSignature(identity.privateKey, signedPreKeyPair.publicKey.serialize())
        val preKeys = (1..10).joinToString(",") { keyId ->
            val pair = Curve.generateKeyPair()
            """{"keyId":$keyId,"publicKey":"${b64(pair.publicKey.serialize())}"}"""
        }
        return buildString {
            append("""{"registrationId":${1000 + deviceId},"deviceId":$deviceId,"deviceName":"sealed-device",""")
            append(""""identityKey":"${identity.publicKeyBase64}",""")
            append(""""signedPreKeyId":$deviceId,""")
            append(""""signedPreKey":"${b64(signedPreKeyPair.publicKey.serialize())}",""")
            append(""""signedPreKeySignature":"${b64(signature)}","preKeys":[$preKeys]}""")
        }
    }

    private fun newIdentity(): KeyPairMaterial {
        val pair = Curve.generateKeyPair()
        return KeyPairMaterial(b64(pair.publicKey.serialize()), pair.privateKey)
    }

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    private data class KeyPairMaterial(
        val publicKeyBase64: String,
        val privateKey: org.signal.libsignal.protocol.ecc.ECPrivateKey,
    )

    private suspend fun ApplicationTestBuilder.uploadKeys(token: String, identity: KeyPairMaterial, deviceId: Int) {
        val response = client.post("/api/keys/upload") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(keyPackage(identity, deviceId))
        }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
    }

    private suspend fun ApplicationTestBuilder.requestCertificate(token: String, deviceId: Int) =
        client.get("/api/e2ee/sealed-sender/certificate?deviceId=$deviceId") {
            header(HttpHeaders.Authorization, "Bearer $token")
        }

    @Test
    fun `certificate rejects out of range device ids`() = testApplication {
        application { moduleUnderTest() }
        val token = register("Range", "range@example.com")
        uploadKeys(token, newIdentity(), 1)

        listOf(-1, 0, 256, "not-a-number").forEach { raw ->
            val response = client.get("/api/e2ee/sealed-sender/certificate?deviceId=$raw") {
                header(HttpHeaders.Authorization, "Bearer $token")
            }
            assertEquals(HttpStatusCode.BadRequest, response.status, "deviceId=$raw: ${response.bodyAsText()}")
        }
    }

    @Test
    fun `certificate rejects device bound to another account`() = testApplication {
        application { moduleUnderTest() }
        val attackerToken = register("Attacker", "attacker@example.com")
        uploadKeys(attackerToken, newIdentity(), 1)

        val victimToken = register("Victim", "victim@example.com")
        uploadKeys(victimToken, newIdentity(), 4)

        val response = requestCertificate(attackerToken, 4)
        assertEquals(HttpStatusCode.Forbidden, response.status, response.bodyAsText())
    }

    @Test
    fun `certificate rejects unconfirmed bound device`() = testApplication {
        application { moduleUnderTest() }
        val firstToken = register("Pending", "pending@example.com")
        uploadKeys(firstToken, newIdentity(), 1)

        // 第二个登录会话上传新槽位：signald 侧按 B03 生成 PENDING，但会话会绑定到该槽。
        val pendingToken = login("pending@example.com")
        uploadKeys(pendingToken, newIdentity(), 2)

        val response = requestCertificate(pendingToken, 2)
        assertEquals(HttpStatusCode.Forbidden, response.status, response.bodyAsText())
    }

    @Test
    fun `certificate rejects session without device binding`() = testApplication {
        application { moduleUnderTest() }
        val token = register("Unbound", "unbound@example.com")

        val response = requestCertificate(token, 1)
        assertEquals(HttpStatusCode.Forbidden, response.status, response.bodyAsText())
    }

    @Test
    fun `certificate issues for confirmed bound device`() = testApplication {
        application { moduleUnderTest() }
        val token = register("Bound", "bound@example.com")
        uploadKeys(token, newIdentity(), 2)

        val response = requestCertificate(token, 2)
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        val body = json.parseToJsonElement(response.bodyAsText()) as JsonObject
        assertTrue(body["certificate"]!!.jsonPrimitive.content.isNotBlank())
        assertEquals("2", body["deviceId"]!!.jsonPrimitive.content)

        // 无 query 参数时只按会话绑定取设备号，不回退到默认设备 1。
        val omitted = client.get("/api/e2ee/sealed-sender/certificate") {
            header(HttpHeaders.Authorization, "Bearer $token")
        }
        assertEquals(HttpStatusCode.OK, omitted.status, omitted.bodyAsText())
        val omittedBody = json.parseToJsonElement(omitted.bodyAsText()) as JsonObject
        assertEquals("2", omittedBody["deviceId"]!!.jsonPrimitive.content)
    }
}
