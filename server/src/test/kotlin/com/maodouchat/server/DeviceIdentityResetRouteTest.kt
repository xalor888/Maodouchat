package com.maodouchat.server

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.AuthSessions
import com.maodouchat.server.db.SignalDevices
import com.maodouchat.server.db.SignalKeys
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureRouting
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.service.AiGateway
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
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.signal.libsignal.protocol.ecc.Curve
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * D10 路由级回归：单设备重装死锁的出口。
 *
 * 复现路径（修复前）：device1 identity=A 自确认 → 重装后用 identity=B 传 device1 得 409 →
 * 换 device2 得 PENDING → 自批 403 → 删 device1 400。修复后：显式 reset（密码二次确认）
 * 清空身份，下一次 upload 命中首设备自确认。
 */
class DeviceIdentityResetRouteTest {

    private val json = Json { ignoreUnknownKeys = true }

    private class TestAiGateway : AiGateway {
        override val model: String = "test-model"
    }

    private fun Application.moduleUnderTest() {
        System.setProperty(
            "DATABASE_URL",
            "jdbc:h2:mem:device-reset-${kotlin.random.Random.nextInt(1_000_000)}-" +
                "${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1",
        )
        System.setProperty("DATABASE_DRIVER", "org.h2.Driver")
        System.setProperty("JWT_SECRET", "test-secret-12345678901234567890")
        System.setProperty("SEED_DEMO_USERS", "false")
        System.setProperty("AUTH_RATE_LIMIT_PER_MINUTE", "1000")
        Database.connect(ServerConfig.databaseUrl, driver = ServerConfig.databaseDriver)
        initDatabase()
        val userRepo = UserRepository()
        configureAuthentication()
        configureSerialization()
        configureStatusPages()
        configureRouting(userRepo = userRepo, postRepo = PostRepository(), aiGateway = TestAiGateway())
    }

    private suspend fun ApplicationTestBuilder.register(): Triple<String, String, String> {
        val response = client.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Reset","email":"reset@example.com","password":"password123"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        val body = json.parseToJsonElement(response.bodyAsText()) as JsonObject
        return Triple(
            body["token"]!!.jsonPrimitive.content,
            body["userId"]!!.jsonPrimitive.content,
            body["refreshToken"]?.jsonPrimitive?.content.orEmpty(),
        )
    }

    private fun keyPackage(identity: KeyPairMaterial, deviceId: Int): String {
        val signedPreKeyPair = Curve.generateKeyPair()
        val signature = Curve.calculateSignature(identity.privateKey, signedPreKeyPair.publicKey.serialize())
        val preKeys = (1..10).joinToString(",") { keyId ->
            val pair = Curve.generateKeyPair()
            """{"keyId":$keyId,"publicKey":"${b64(pair.publicKey.serialize())}"}"""
        }
        return buildString {
            append("""{"registrationId":${1000 + deviceId},"deviceId":$deviceId,"deviceName":"reset-device",""")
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

    private suspend fun ApplicationTestBuilder.login(): String {
        val response = client.post("/api/auth/login") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"reset@example.com","password":"password123"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        val body = json.parseToJsonElement(response.bodyAsText()) as JsonObject
        return body["token"]!!.jsonPrimitive.content
    }

    @Test
    fun `reset with wrong password is refused and leaves identity intact`() = testApplication {
        application { moduleUnderTest() }
        val (token, userId, _) = register()
        val identity = newIdentity()

        val upload = client.post("/api/keys/upload") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(keyPackage(identity, 1))
        }
        assertEquals(HttpStatusCode.OK, upload.status, upload.bodyAsText())

        val denied = client.post("/api/keys/devices/reset") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody("""{"password":"definitely-wrong"}""")
        }
        val deniedText = denied.bodyAsText()
        assertEquals(HttpStatusCode.Forbidden, denied.status, deniedText)
        assertEquals("WRONG_PASSWORD", (json.parseToJsonElement(deniedText) as JsonObject)["code"]?.jsonPrimitive?.content)
        assertEquals(1, deviceRows(userId))
        assertTrue(deviceStatus(userId, 1) == "CONFIRMED")
    }

    @Test
    fun `reset unblocks reinstall and the next upload self-confirms`() = testApplication {
        application { moduleUnderTest() }
        val (token, userId, _) = register()
        val installed = newIdentity()
        val reinstalled = newIdentity()

        assertEquals(
            HttpStatusCode.OK,
            client.post("/api/keys/upload") {
                header(HttpHeaders.Authorization, "Bearer $token")
                contentType(ContentType.Application.Json)
                setBody(keyPackage(installed, 1))
            }.status,
        )
        // 重装后是重新登录：新 auth session 未绑定设备槽，才会走到 IDENTITY_MISMATCH。
        val reinstallToken = login()
        val mismatch = client.post("/api/keys/upload") {
            header(HttpHeaders.Authorization, "Bearer $reinstallToken")
            contentType(ContentType.Application.Json)
            setBody(keyPackage(reinstalled, 1))
        }
        assertEquals(HttpStatusCode.Conflict, mismatch.status, mismatch.bodyAsText())
        assertTrue(mismatch.bodyAsText().contains("DEVICE_IDENTITY_MISMATCH"))

        // 身份不一致会按 B03 策略吊销该 auth session（防错误本地密钥继续绑定），
        // 客户端 recovery 必须重新登录后再换槽上传——这正是复现脚本的 step 3。
        val recoveryToken = login()
        val pending = client.post("/api/keys/upload") {
            header(HttpHeaders.Authorization, "Bearer $recoveryToken")
            contentType(ContentType.Application.Json)
            setBody(keyPackage(reinstalled, 2))
        }
        assertEquals(HttpStatusCode.OK, pending.status, pending.bodyAsText())
        assertEquals("PENDING", deviceStatus(userId, 2))

        val reset = client.post("/api/keys/devices/reset") {
            header(HttpHeaders.Authorization, "Bearer $recoveryToken")
            contentType(ContentType.Application.Json)
            setBody("""{"password":"password123"}""")
        }
        assertEquals(HttpStatusCode.OK, reset.status, reset.bodyAsText())
        assertTrue(reset.bodyAsText().contains("\"status\":\"ok\""))
        assertEquals(0, deviceRows(userId))
        assertEquals(0, keyRows(userId))
        assertNull(boundSignalDeviceId(userId), "登录态保留但设备绑定必须解除")

        val afterReset = client.post("/api/keys/upload") {
            header(HttpHeaders.Authorization, "Bearer $recoveryToken")
            contentType(ContentType.Application.Json)
            setBody(keyPackage(reinstalled, 2))
        }
        assertEquals(HttpStatusCode.OK, afterReset.status, afterReset.bodyAsText())
        assertEquals("CONFIRMED", deviceStatus(userId, 2))
    }

    private fun deviceRows(userId: String): Int = transaction {
        SignalDevices.selectAll().where { SignalDevices.userId eq userId }.count().toInt()
    }

    private fun keyRows(userId: String): Int = transaction {
        SignalKeys.selectAll().where { SignalKeys.userId eq userId }.count().toInt()
    }

    private fun deviceStatus(userId: String, deviceId: Int): String? = transaction {
        SignalDevices.selectAll().where {
            (SignalDevices.userId eq userId) and (SignalDevices.deviceId eq deviceId)
        }.firstOrNull()?.get(SignalDevices.status)
    }

    private fun boundSignalDeviceId(userId: String): Int? = transaction {
        AuthSessions.selectAll().where {
            (AuthSessions.userId eq userId) and AuthSessions.signalDeviceId.isNotNull()
        }.firstOrNull()?.get(AuthSessions.signalDeviceId)
    }
}
