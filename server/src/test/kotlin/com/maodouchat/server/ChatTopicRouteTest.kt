package com.maodouchat.server

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.ChatTopicMessages
import com.maodouchat.server.db.ChatTopics
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.MessagingV2Envelopes
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.model.WsMessage
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureRouting
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureSockets
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.ConversationStateDeletion
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.SignalingRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.service.CallInviteRateLimiter
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.application.Application
import io.ktor.server.testing.testApplication
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChatTopicRouteTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun Application.moduleUnderTest() {
        System.setProperty(
            "DATABASE_URL",
            "jdbc:h2:mem:chat_topics_route_${counter.incrementAndGet()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        )
        System.setProperty("DATABASE_DRIVER", "org.h2.Driver")
        System.setProperty("JWT_SECRET", "test-secret-12345678901234567890")
        System.setProperty("AUTH_RATE_LIMIT_PER_MINUTE", "1000")
        Database.connect(ServerConfig.databaseUrl, driver = ServerConfig.databaseDriver)
        initDatabase()
        val userRepo = UserRepository()
        val postRepo = PostRepository()
        val signalingRepo = SignalingRepository()
        val callInviteRateLimiter = CallInviteRateLimiter()
        configureAuthentication()
        configureSerialization()
        configureStatusPages()
        configureSockets(userRepo, signalingRepo = signalingRepo, callInviteRateLimiter = callInviteRateLimiter)
        configureRouting(
            userRepo = userRepo,
            postRepo = postRepo,
            aiGateway = FakeAiGateway(),
            signalingRepo = signalingRepo,
            callInviteRateLimiter = callInviteRateLimiter,
        )
    }

    private suspend fun HttpClient.registerUser(name: String, email: String): Pair<String, String> {
        val resp = post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"$name","email":"$email","password":"password123"}""")
        }
        assertEquals(HttpStatusCode.OK, resp.status, "register failed: ${resp.bodyAsText()}")
        val root = json.parseToJsonElement(resp.bodyAsText()).jsonObject
        return root["userId"]!!.jsonPrimitive.content to
            root["token"]!!.jsonPrimitive.content
    }

    private fun seedChat(
        chatId: String,
        chatType: String,
        isGroup: Boolean,
        members: List<Triple<String, String, Long>>,
    ) {
        transaction {
            Chats.insert {
                it[id] = chatId
                it[Chats.isGroup] = isGroup
                it[Chats.chatType] = chatType
                it[groupName] = "Chat $chatId"
            }
            members.forEach { (userId, role, mutedUntil) ->
                ChatParticipants.insert {
                    it[ChatParticipants.chatId] = chatId
                    it[ChatParticipants.userId] = userId
                    it[ChatParticipants.role] = role
                    it[ChatParticipants.joinedAt] = 1_000L
                    it[ChatParticipants.mutedUntil] = mutedUntil
                }
            }
        }
    }

    private fun seedMessage(
        messageId: String,
        chatId: String,
        senderId: String,
        recipientId: String,
        ciphertext: String,
        recordClass: String = "MESSAGE",
    ) {
        transaction {
            MessagingV2Messages.insert {
                it[id] = messageId
                it[conversationId] = chatId
                it[senderUserId] = senderId
                it[senderDeviceId] = 1
                it[kind] = "TEXT"
                it[MessagingV2Messages.recordClass] = recordClass
                it[clientTimestamp] = 1_000L
                it[serverTimestamp] = 1_000L
                it[requestDigest] = "digest_$messageId"
            }
            MessagingV2Envelopes.insert {
                it[id] = "env_$messageId"
                it[MessagingV2Envelopes.messageId] = messageId
                it[recipientUserId] = recipientId
                it[recipientDeviceId] = 1
                it[ciphertextType] = "SIGNAL"
                it[MessagingV2Envelopes.ciphertext] = ciphertext
                it[serverTimestamp] = 1_000L
            }
        }
    }

    @Test
    fun `group topic crud enforces permissions, mute, closed state, cascades, and e2ee boundary`() = testApplication {
        application { moduleUnderTest() }
        val wsClient = createClient { install(WebSockets) }
        val (ownerId, ownerToken) = client.registerUser("Owner", "topic_owner@example.com")
        val (adminId, adminToken) = client.registerUser("Admin", "topic_admin@example.com")
        val (memberId, memberToken) = client.registerUser("Member", "topic_member@example.com")
        val (_, outsiderToken) = client.registerUser("Outsider", "topic_outsider@example.com")

        val groupId = "grp_topics_1"
        seedChat(
            chatId = groupId,
            chatType = "GROUP",
            isGroup = true,
            members = listOf(
                Triple(ownerId, "OWNER", 0L),
                Triple(adminId, "ADMIN", 0L),
                Triple(memberId, "MEMBER", 0L),
            ),
        )
        val secretChatId = "sec_topics_1"
        seedChat(
            chatId = secretChatId,
            chatType = "SECRET",
            isGroup = false,
            members = listOf(Triple(ownerId, "OWNER", 0L), Triple(memberId, "MEMBER", 0L)),
        )
        val directChatId = "dir_topics_1"
        seedChat(
            chatId = directChatId,
            chatType = "DIRECT",
            isGroup = false,
            members = listOf(Triple(ownerId, "OWNER", 0L), Triple(memberId, "MEMBER", 0L)),
        )
        val channelId = "ch_topics_1"
        seedChat(
            chatId = channelId,
            chatType = "CHANNEL",
            isGroup = false,
            members = listOf(Triple(ownerId, "OWNER", 0L), Triple(memberId, "MEMBER", 0L)),
        )
        val secretCipher = "OPAQUE-E2EE-SENTINEL-987654"
        seedMessage("m_member", groupId, memberId, ownerId, secretCipher)
        seedMessage("m_owner", groupId, ownerId, memberId, "OWNER-CIPHERTEXT-123")
        seedMessage("m_internal", groupId, memberId, ownerId, "INTERNAL-CIPHER", recordClass = "INTERNAL")

        val secretTopics = client.get("/api/chats/$secretChatId/topics") {
            header(HttpHeaders.Authorization, "Bearer $ownerToken")
        }
        assertEquals(HttpStatusCode.BadRequest, secretTopics.status)
        assertEquals(
            "TOPIC_NOT_GROUP",
            json.parseToJsonElement(secretTopics.bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content,
        )
        assertEquals(
            HttpStatusCode.BadRequest,
            client.get("/api/chats/$directChatId/topics") { header(HttpHeaders.Authorization, "Bearer $ownerToken") }.status,
        )
        assertEquals(
            HttpStatusCode.BadRequest,
            client.get("/api/chats/$channelId/topics") { header(HttpHeaders.Authorization, "Bearer $ownerToken") }.status,
        )
        assertEquals(
            HttpStatusCode.Forbidden,
            client.get("/api/chats/$groupId/topics") { header(HttpHeaders.Authorization, "Bearer $outsiderToken") }.status,
        )

        val createForbidden = client.post("/api/chats/$groupId/topics") {
            header(HttpHeaders.Authorization, "Bearer $memberToken")
            contentType(ContentType.Application.Json)
            setBody("""{"title":"Nope","iconEmoji":"💬"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, createForbidden.status)
        assertEquals("TOPIC_FORBIDDEN", json.parseToJsonElement(createForbidden.bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content)

        val missingTopic = client.delete("/api/chats/$groupId/topics/topic_missing") {
            header(HttpHeaders.Authorization, "Bearer $ownerToken")
        }
        assertEquals(HttpStatusCode.NotFound, missingTopic.status)
        assertEquals(
            "TOPIC_NOT_FOUND",
            json.parseToJsonElement(missingTopic.bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content,
        )

        wsClient.webSocket(request = {
            url("/ws")
            header(HttpHeaders.Authorization, "Bearer $memberToken")
        }) {
            val createdResp = client.post("/api/chats/$groupId/topics") {
                header(HttpHeaders.Authorization, "Bearer $ownerToken")
                contentType(ContentType.Application.Json)
                setBody("""{"title":"  Release   Plan ","iconEmoji":"📢"}""")
            }
            assertEquals(HttpStatusCode.Created, createdResp.status, createdResp.bodyAsText())
            val created = json.parseToJsonElement(createdResp.bodyAsText()).jsonObject
            val topicId = created["id"]!!.jsonPrimitive.content
            assertEquals("Release Plan", created["title"]!!.jsonPrimitive.content)

            val wsFrame = withTimeout(3_000L) { incoming.receive() as Frame.Text }
            val wsMsg = json.decodeFromString(WsMessage.serializer(), wsFrame.readText())
            assertEquals("CHAT_TOPICS_CHANGED", wsMsg.type)
            val wsPayload = json.parseToJsonElement(wsMsg.payload).jsonObject
            assertEquals(setOf("chatId"), wsPayload.keys)
            assertEquals(groupId, wsPayload["chatId"]!!.jsonPrimitive.content)
            assertFalse(wsMsg.payload.contains("Release Plan"))
            assertFalse(wsMsg.payload.contains(secretCipher))

            val dupResp = client.post("/api/chats/$groupId/topics") {
                header(HttpHeaders.Authorization, "Bearer $adminToken")
                contentType(ContentType.Application.Json)
                setBody("""{"title":"release plan","iconEmoji":"💡"}""")
            }
            assertEquals(HttpStatusCode.Conflict, dupResp.status)
            assertEquals("TOPIC_DUPLICATE_TITLE", json.parseToJsonElement(dupResp.bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content)

            val ownAssign = client.put("/api/chats/$groupId/messages/m_member/topic") {
                header(HttpHeaders.Authorization, "Bearer $memberToken")
                contentType(ContentType.Application.Json)
                setBody("""{"topicId":"$topicId"}""")
            }
            assertEquals(HttpStatusCode.OK, ownAssign.status, ownAssign.bodyAsText())

            val otherAssign = client.put("/api/chats/$groupId/messages/m_owner/topic") {
                header(HttpHeaders.Authorization, "Bearer $memberToken")
                contentType(ContentType.Application.Json)
                setBody("""{"topicId":"$topicId"}""")
            }
            assertEquals(HttpStatusCode.Forbidden, otherAssign.status)

            val internalAssign = client.put("/api/chats/$groupId/messages/m_internal/topic") {
                header(HttpHeaders.Authorization, "Bearer $ownerToken")
                contentType(ContentType.Application.Json)
                setBody("""{"topicId":"$topicId"}""")
            }
            assertEquals(HttpStatusCode.NotFound, internalAssign.status)

            val closeResp = client.put("/api/chats/$groupId/topics/$topicId") {
                header(HttpHeaders.Authorization, "Bearer $adminToken")
                contentType(ContentType.Application.Json)
                setBody("""{"isPinned":true,"isClosed":true}""")
            }
            assertEquals(HttpStatusCode.OK, closeResp.status, closeResp.bodyAsText())
            val updated = json.parseToJsonElement(closeResp.bodyAsText()).jsonObject
            assertTrue(updated["isPinned"]!!.jsonPrimitive.boolean)
            assertTrue(updated["isClosed"]!!.jsonPrimitive.boolean)

            val closedUnassign = client.put("/api/chats/$groupId/messages/m_member/topic") {
                header(HttpHeaders.Authorization, "Bearer $memberToken")
                contentType(ContentType.Application.Json)
                setBody("""{"topicId":null}""")
            }
            assertEquals(HttpStatusCode.Forbidden, closedUnassign.status)
            assertEquals("TOPIC_CLOSED", json.parseToJsonElement(closedUnassign.bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content)

            val adminAssignClosed = client.put("/api/chats/$groupId/messages/m_owner/topic") {
                header(HttpHeaders.Authorization, "Bearer $adminToken")
                contentType(ContentType.Application.Json)
                setBody("""{"topicId":"$topicId"}""")
            }
            assertEquals(HttpStatusCode.OK, adminAssignClosed.status)

            val memberSnapshotResp = client.get("/api/chats/$groupId/topics") {
                header(HttpHeaders.Authorization, "Bearer $memberToken")
            }
            assertEquals(HttpStatusCode.OK, memberSnapshotResp.status)
            val memberSnapshot = json.parseToJsonElement(memberSnapshotResp.bodyAsText()).jsonObject
            assertFalse(memberSnapshot["canManageTopics"]!!.jsonPrimitive.boolean)
            assertTrue(memberSnapshot["canAssignOwnMessages"]!!.jsonPrimitive.boolean)
            assertEquals(2, memberSnapshot["assignments"]!!.jsonArray.size)
            assertFalse(memberSnapshotResp.bodyAsText().contains(secretCipher))

            transaction {
                ChatParticipants.update({
                    (ChatParticipants.chatId eq groupId) and (ChatParticipants.userId eq memberId)
                }) { it[mutedUntil] = System.currentTimeMillis() + 60_000L }
            }
            val reopenResp = client.put("/api/chats/$groupId/topics/$topicId") {
                header(HttpHeaders.Authorization, "Bearer $ownerToken")
                contentType(ContentType.Application.Json)
                setBody("""{"isClosed":false}""")
            }
            assertEquals(HttpStatusCode.OK, reopenResp.status)

            val mutedAssign = client.put("/api/chats/$groupId/messages/m_member/topic") {
                header(HttpHeaders.Authorization, "Bearer $memberToken")
                contentType(ContentType.Application.Json)
                setBody("""{"topicId":null}""")
            }
            assertEquals(HttpStatusCode.Forbidden, mutedAssign.status)
            assertEquals("TOPIC_MUTED", json.parseToJsonElement(mutedAssign.bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content)

            val deleteResp = client.delete("/api/chats/$groupId/topics/$topicId") {
                header(HttpHeaders.Authorization, "Bearer $adminToken")
            }
            assertEquals(HttpStatusCode.OK, deleteResp.status)

            transaction {
                assertEquals(0L, ChatTopics.selectAll().where { ChatTopics.chatId eq groupId }.count())
                assertEquals(0L, ChatTopicMessages.selectAll().where { ChatTopicMessages.chatId eq groupId }.count())
                val storedCipher = MessagingV2Envelopes.selectAll()
                    .where { MessagingV2Envelopes.messageId eq "m_member" }
                    .single()[MessagingV2Envelopes.ciphertext]
                assertEquals(secretCipher, storedCipher)
            }
        }
    }

    @Test
    fun `deleting conversation cleans up topics and message assignments`() = testApplication {
        application { moduleUnderTest() }
        val (ownerId, ownerToken) = client.registerUser("DelOwner", "topic_del@example.com")
        val groupId = "grp_topics_del"
        seedChat(groupId, "GROUP", isGroup = true, members = listOf(Triple(ownerId, "OWNER", 0L)))
        seedMessage("m1", groupId, ownerId, ownerId, "CIPHER-1")

        val createResp = client.post("/api/chats/$groupId/topics") {
            header(HttpHeaders.Authorization, "Bearer $ownerToken")
            contentType(ContentType.Application.Json)
            setBody("""{"title":"Cleanup","iconEmoji":"📌"}""")
        }
        assertEquals(HttpStatusCode.Created, createResp.status)
        val topicId = json.parseToJsonElement(createResp.bodyAsText()).jsonObject["id"]!!.jsonPrimitive.content

        assertEquals(
            HttpStatusCode.OK,
            client.put("/api/chats/$groupId/messages/m1/topic") {
                header(HttpHeaders.Authorization, "Bearer $ownerToken")
                contentType(ContentType.Application.Json)
                setBody("""{"topicId":"$topicId"}""")
            }.status,
        )

        transaction {
            ConversationStateDeletion.deleteConversation(groupId)
            assertEquals(0L, ChatTopics.selectAll().where { ChatTopics.chatId eq groupId }.count())
            assertEquals(0L, ChatTopicMessages.selectAll().where { ChatTopicMessages.chatId eq groupId }.count())
        }
    }

    private companion object {
        val counter = AtomicInteger()
    }
}
