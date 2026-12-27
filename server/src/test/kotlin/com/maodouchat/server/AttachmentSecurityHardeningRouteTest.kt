package com.maodouchat.server

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.EncryptedAttachments
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.SystemSettings
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.messaging.v2.MessagingV2RecordClass
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureRateLimit
import com.maodouchat.server.plugins.configureRouting
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.AttachmentStatus
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.service.AiGateway
import com.maodouchat.server.service.BlobStore
import com.maodouchat.server.service.RuntimeConfigService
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
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.transaction
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * P1-SRV-03 附件安全回归：下载过期顺序、媒体开关、频道/拉黑门禁、IP 黑名单。
 */
class AttachmentSecurityHardeningRouteTest {

    private val json = Json { ignoreUnknownKeys = true }

    private companion object {
        val storageDir: String = Files.createTempDirectory("maodouchat-att-sec-").toString()
    }

    private class TestAiGateway : AiGateway {
        override val model: String = "test-model"
    }

    private fun Application.moduleUnderTest(installRateLimit: Boolean = false) {
        System.setProperty(
            "DATABASE_URL",
            "jdbc:h2:mem:attachment-security-${kotlin.random.Random.nextInt(1_000_000)}-" +
                "${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1",
        )
        System.setProperty("DATABASE_DRIVER", "org.h2.Driver")
        System.setProperty("JWT_SECRET", "test-secret-12345678901234567890")
        System.setProperty("SEED_DEMO_USERS", "false")
        System.setProperty("AUTH_RATE_LIMIT_PER_MINUTE", "1000")
        System.setProperty("STORAGE_DIR", storageDir)
        Database.connect(ServerConfig.databaseUrl, driver = ServerConfig.databaseDriver)
        initDatabase()
        if (installRateLimit) {
            transaction {
                SystemSettings.insert {
                    it[SystemSettings.key] = RuntimeConfigService.KEY_IP_BLOCKLIST
                    it[SystemSettings.value] = "localhost,127.0.0.1,::1,0:0:0:0:0:0:0:1"
                    it[SystemSettings.updatedAt] = System.currentTimeMillis()
                    it[SystemSettings.updatedBy] = "test"
                }
            }
            RuntimeConfigService.invalidate()
        }
        configureAuthentication()
        configureSerialization()
        configureStatusPages()
        if (installRateLimit) configureRateLimit()
        configureRouting(userRepo = UserRepository(), postRepo = PostRepository(), aiGateway = TestAiGateway())
    }

    private suspend fun ApplicationTestBuilder.register(name: String, email: String): Pair<String, String> {
        val response = client.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"$name","email":"$email","password":"password123"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        val body = json.parseToJsonElement(response.bodyAsText()) as JsonObject
        return body["token"]!!.jsonPrimitive.content to body["userId"]!!.jsonPrimitive.content
    }

    private suspend fun ApplicationTestBuilder.createDirectChat(token: String, peerUserId: String): String {
        val response = client.post("/api/chats") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody("""{"participantIds":["$peerUserId"],"isGroup":false}""")
        }
        assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
        return (json.parseToJsonElement(response.bodyAsText()) as JsonObject)["id"]!!.jsonPrimitive.content
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun writeBlob(attachmentId: String, bytes: ByteArray) {
        val temp = BlobStore.createTempFile(attachmentId)
        temp.writeBytes(bytes)
        BlobStore.finalizeUpload(attachmentId, temp)
    }

    @Test
    fun `expired committed attachment does not delete its blob`() = testApplication {
        application { moduleUnderTest() }
        val (senderToken, senderId) = register("Sender", "expired-sender@example.com")
        val (peerToken, peerId) = register("Peer", "expired-peer@example.com")
        val chatId = createDirectChat(senderToken, peerId)

        val attachmentId = "att_${UUID.randomUUID().toString().replace("-", "")}"
        val messageId = "msg_expired_committed"
        val payload = ByteArray(32) { it.toByte() }
        writeBlob(attachmentId, payload)
        transaction {
            MessagingV2Messages.insert {
                it[MessagingV2Messages.id] = messageId
                it[MessagingV2Messages.conversationId] = chatId
                it[MessagingV2Messages.senderUserId] = senderId
                it[MessagingV2Messages.senderDeviceId] = 1
                it[MessagingV2Messages.kind] = "DATA"
                it[MessagingV2Messages.recordClass] = MessagingV2RecordClass.MESSAGE
                it[MessagingV2Messages.clientTimestamp] = System.currentTimeMillis()
                it[MessagingV2Messages.serverTimestamp] = System.currentTimeMillis()
                it[MessagingV2Messages.requestDigest] = "0".repeat(64)
            }
            EncryptedAttachments.insert {
                it[EncryptedAttachments.id] = attachmentId
                it[EncryptedAttachments.chatId] = chatId
                it[EncryptedAttachments.uploaderId] = senderId
                it[EncryptedAttachments.messageId] = messageId
                it[EncryptedAttachments.cipherSha256] = sha256Hex(payload)
                it[EncryptedAttachments.cipherSize] = payload.size.toLong()
                it[EncryptedAttachments.uploadedBytes] = payload.size.toLong()
                it[EncryptedAttachments.status] = AttachmentStatus.COMMITTED.dbValue
                it[EncryptedAttachments.createdAt] = System.currentTimeMillis()
                it[EncryptedAttachments.expiresAt] = System.currentTimeMillis() - 60_000L
            }
        }

        val response = client.get("/api/attachments/$attachmentId") {
            header(HttpHeaders.Authorization, "Bearer $peerToken")
        }
        // 上传 TTL 已过但记录仍 COMMITTED：可返回 Gone，但绝不能删除已提交的 blob。
        assertEquals(HttpStatusCode.Gone, response.status, response.bodyAsText())
        assertTrue(BlobStore.resolve(attachmentId)?.isFile == true, "已提交附件的 blob 被过期下载路径误删")
    }

    @Test
    fun `client attachment uploads fail closed when media upload is disabled`() = testApplication {
        application { moduleUnderTest() }
        val (token, _) = register("Media", "media-toggle@example.com")
        val (_, peerId) = register("MediaPeer", "media-toggle-peer@example.com")
        val chatId = createDirectChat(token, peerId)
        val payload = ByteArray(32) { it.toByte() }
        val hash = sha256Hex(payload)

        // 开关打开时先建一个上传会话，后续验证 chunk 路径也会被开关挡住。
        val created = client.post("/api/attachment-uploads") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody("""{"chatId":"$chatId","messageId":"msg_media_chunk","cipherSha256":"$hash","cipherSize":32}""")
        }
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        val attachmentId = (json.parseToJsonElement(created.bodyAsText()) as JsonObject)["id"]!!.jsonPrimitive.content

        transaction {
            SystemSettings.insert {
                it[SystemSettings.key] = RuntimeConfigService.KEY_MEDIA_UPLOAD_ENABLED
                it[SystemSettings.value] = "false"
                it[SystemSettings.updatedAt] = System.currentTimeMillis()
                it[SystemSettings.updatedBy] = "test"
            }
        }
        RuntimeConfigService.invalidate()

        val newSession = client.post("/api/attachment-uploads") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody("""{"chatId":"$chatId","messageId":"msg_media_disabled","cipherSha256":"$hash","cipherSize":32}""")
        }
        assertEquals(HttpStatusCode.Forbidden, newSession.status, newSession.bodyAsText())

        val direct = client.post("/api/attachments?chatId=$chatId&messageId=msg_media_direct") {
            header(HttpHeaders.Authorization, "Bearer $token")
            header(com.maodouchat.server.plugins.ATTACHMENT_HASH_HEADER, hash)
            contentType(ContentType.Application.OctetStream)
            setBody(payload)
        }
        assertEquals(HttpStatusCode.Forbidden, direct.status, direct.bodyAsText())

        val chunk = client.put("/api/attachment-uploads/$attachmentId?offset=0") {
            header(HttpHeaders.Authorization, "Bearer $token")
            header(com.maodouchat.server.plugins.ATTACHMENT_CHUNK_HASH_HEADER, hash)
            contentType(ContentType.Application.OctetStream)
            setBody(payload)
        }
        assertEquals(HttpStatusCode.Forbidden, chunk.status, chunk.bodyAsText())
    }

    @Test
    fun `attachment uploads enforce channel owner and direct block policy`() = testApplication {
        application { moduleUnderTest() }
        val payload = ByteArray(32) { it.toByte() }
        val hash = sha256Hex(payload)

        val (ownerToken, _) = register("ChannelOwner", "channel-owner@example.com")
        val (memberToken, memberId) = register("ChannelMember", "channel-member@example.com")
        val channel = client.post("/api/chats") {
            header(HttpHeaders.Authorization, "Bearer $ownerToken")
            contentType(ContentType.Application.Json)
            setBody(
                """{"participantIds":["$memberId"],"isGroup":true,"groupName":"Readonly","chatType":"CHANNEL"}"""
            )
        }
        assertEquals(HttpStatusCode.Created, channel.status, channel.bodyAsText())
        val channelId = (json.parseToJsonElement(channel.bodyAsText()) as JsonObject)["id"]!!.jsonPrimitive.content

        val memberSession = client.post("/api/attachment-uploads") {
            header(HttpHeaders.Authorization, "Bearer $memberToken")
            contentType(ContentType.Application.Json)
            setBody("""{"chatId":"$channelId","messageId":"msg_channel_member","cipherSha256":"$hash","cipherSize":32}""")
        }
        assertEquals(HttpStatusCode.Forbidden, memberSession.status, memberSession.bodyAsText())

        val memberDirect = client.post("/api/attachments?chatId=$channelId&messageId=msg_channel_direct") {
            header(HttpHeaders.Authorization, "Bearer $memberToken")
            header(com.maodouchat.server.plugins.ATTACHMENT_HASH_HEADER, hash)
            contentType(ContentType.Application.OctetStream)
            setBody(payload)
        }
        assertEquals(HttpStatusCode.Forbidden, memberDirect.status, memberDirect.bodyAsText())

        // 对照：频道 OWNER 仍可创建上传会话。
        val ownerSession = client.post("/api/attachment-uploads") {
            header(HttpHeaders.Authorization, "Bearer $ownerToken")
            contentType(ContentType.Application.Json)
            setBody("""{"chatId":"$channelId","messageId":"msg_channel_owner","cipherSha256":"$hash","cipherSize":32}""")
        }
        assertEquals(HttpStatusCode.Created, ownerSession.status, ownerSession.bodyAsText())

        val promote = client.put("/api/chats/$channelId/members/$memberId/role") {
            header(HttpHeaders.Authorization, "Bearer $ownerToken")
            contentType(ContentType.Application.Json)
            setBody("""{"role":"ADMIN"}""")
        }
        assertEquals(HttpStatusCode.OK, promote.status, promote.bodyAsText())

        val adminSession = client.post("/api/attachment-uploads") {
            header(HttpHeaders.Authorization, "Bearer $memberToken")
            contentType(ContentType.Application.Json)
            setBody("""{"chatId":"$channelId","messageId":"msg_channel_admin","cipherSha256":"$hash","cipherSize":32}""")
        }
        assertEquals(HttpStatusCode.Created, adminSession.status, adminSession.bodyAsText())

        val adminDirect = client.post("/api/attachments?chatId=$channelId&messageId=msg_channel_admin_direct") {
            header(HttpHeaders.Authorization, "Bearer $memberToken")
            header(com.maodouchat.server.plugins.ATTACHMENT_HASH_HEADER, hash)
            contentType(ContentType.Application.OctetStream)
            setBody(payload)
        }
        assertEquals(HttpStatusCode.Created, adminDirect.status, adminDirect.bodyAsText())

        val demote = client.put("/api/chats/$channelId/members/$memberId/role") {
            header(HttpHeaders.Authorization, "Bearer $ownerToken")
            contentType(ContentType.Application.Json)
            setBody("""{"role":"MEMBER"}""")
        }
        assertEquals(HttpStatusCode.OK, demote.status, demote.bodyAsText())

        val demotedSession = client.post("/api/attachment-uploads") {
            header(HttpHeaders.Authorization, "Bearer $memberToken")
            contentType(ContentType.Application.Json)
            setBody("""{"chatId":"$channelId","messageId":"msg_channel_demoted","cipherSha256":"$hash","cipherSize":32}""")
        }
        assertEquals(HttpStatusCode.Forbidden, demotedSession.status, demotedSession.bodyAsText())

        val (blockerToken, _) = register("Blocker", "blocker@example.com")
        val (blockedToken, blockedId) = register("Blocked", "blocked@example.com")
        val directChatId = createDirectChat(blockerToken, blockedId)
        val block = client.post("/api/users/block/$blockedId") {
            header(HttpHeaders.Authorization, "Bearer $blockerToken")
        }
        assertEquals(HttpStatusCode.OK, block.status, block.bodyAsText())

        val blockedSession = client.post("/api/attachment-uploads") {
            header(HttpHeaders.Authorization, "Bearer $blockedToken")
            contentType(ContentType.Application.Json)
            setBody("""{"chatId":"$directChatId","messageId":"msg_blocked","cipherSha256":"$hash","cipherSize":32}""")
        }
        assertEquals(HttpStatusCode.Forbidden, blockedSession.status, blockedSession.bodyAsText())

        val blockedDirect = client.post("/api/attachments?chatId=$directChatId&messageId=msg_blocked_direct") {
            header(HttpHeaders.Authorization, "Bearer $blockedToken")
            header(com.maodouchat.server.plugins.ATTACHMENT_HASH_HEADER, hash)
            contentType(ContentType.Application.OctetStream)
            setBody(payload)
        }
        assertEquals(HttpStatusCode.Forbidden, blockedDirect.status, blockedDirect.bodyAsText())
    }

    @Test
    fun `ip blocklist applies before attachment and binary exemptions`() = testApplication {
        application { moduleUnderTest(installRateLimit = true) }

        val attachment = client.post("/api/attachments")
        assertEquals(HttpStatusCode.Forbidden, attachment.status, attachment.bodyAsText())

        val apk = client.get("/api/public/app-update/latest.apk")
        assertEquals(HttpStatusCode.Forbidden, apk.status, apk.bodyAsText())
    }
}
