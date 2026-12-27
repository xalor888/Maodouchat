package com.maodouchat.server

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.AuthSessions
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.ChatTopicMessages
import com.maodouchat.server.db.ChatTopicReadStates
import com.maodouchat.server.db.ChatTopics
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.MessagingV2Envelopes
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.SignalDevices
import com.maodouchat.server.db.SignalKeys
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.messaging.v2.MessagingV2Repository
import com.maodouchat.server.model.WsMessage
import com.maodouchat.server.plugins.ConnectionRegistry
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureMessagingV2Routing
import com.maodouchat.server.plugins.configureRouting
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureSockets
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.ChatTopicRepository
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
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
        configureMessagingV2Routing(MessagingV2Repository())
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

    @Test
    fun `sending v2 message with topicId enforces atomicity, permissions, mute, closed state, replay, and sync`() = testApplication {
        application { moduleUnderTest() }
        val wsClient = createClient { install(WebSockets) }
        val (ownerId, ownerToken) = client.registerUser("SendOwner", "topic_send_owner@example.com")
        val (adminId, adminToken) = client.registerUser("SendAdmin", "topic_send_admin@example.com")
        val (memberId, memberToken) = client.registerUser("SendMember", "topic_send_member@example.com")

        val groupId = "grp_topic_send"
        val directId = "dir_topic_send"
        val channelId = "ch_topic_send"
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
        seedChat(
            chatId = directId,
            chatType = "DIRECT",
            isGroup = false,
            members = listOf(Triple(ownerId, "OWNER", 0L), Triple(memberId, "MEMBER", 0L)),
        )
        seedChat(
            chatId = channelId,
            chatType = "CHANNEL",
            isGroup = false,
            members = listOf(Triple(ownerId, "OWNER", 0L), Triple(memberId, "MEMBER", 0L)),
        )
        transaction {
            listOf(ownerId to 1, adminId to 1, memberId to 1).forEach { (uid, devId) ->
                SignalDevices.insert {
                    it[userId] = uid
                    it[deviceId] = devId
                    it[deviceName] = "$uid-$devId"
                    it[status] = "CONFIRMED"
                    it[confirmedAt] = 1L
                    it[confirmedByDeviceId] = devId
                    it[createdAt] = 1L
                    it[lastSeenAt] = 1L
                }
                listOf("identity_key", "registration_id", "signed_pre_key", "signed_pre_key_signature").forEach { kt ->
                    SignalKeys.insert {
                        it[id] = "$uid-$devId-$kt"
                        it[userId] = uid
                        it[deviceId] = devId
                        it[keyType] = kt
                        it[keyData] = "k"
                        it[createdAt] = 1L
                    }
                }
                AuthSessions.update({ AuthSessions.userId eq uid }) {
                    it[signalDeviceId] = devId
                }
            }
        }
        val memberRevision = transaction {
            Chats.selectAll().where { Chats.id eq groupId }.single()[Chats.memberRevision]
        }

        fun v2Body(
            id: String,
            chatId: String,
            senderId: String,
            topicId: String?,
            kind: String = "DATA",
            revision: Long? = memberRevision,
            ciphertext: String = "OPAQUE-TOPIC-CIPHER-$id",
        ): String {
            val recipients = if (chatId == groupId) listOf(ownerId, adminId, memberId) else listOf(ownerId, memberId)
            val envs = recipients.filterNot { it == senderId }.joinToString(",") { uid ->
                """{"recipientUserId":"$uid","recipientDeviceId":1,"ciphertextType":"SENDER_KEY","ciphertext":"$ciphertext"}"""
            }
            val topicPart = if (topicId == null) "" else ""","topicId":"$topicId""""
            val revPart = if (revision == null) "" else ""","groupRevision":$revision"""
            return """{"id":"$id","conversationId":"$chatId","kind":"$kind","clientTimestamp":1000$revPart,"attachmentIds":[]$topicPart,"envelopes":[$envs]}"""
        }

        val createResp = client.post("/api/chats/$groupId/topics") {
            header(HttpHeaders.Authorization, "Bearer $ownerToken")
            contentType(ContentType.Application.Json)
            setBody("""{"title":"Ops","iconEmoji":"🛠️"}""")
        }
        assertEquals(HttpStatusCode.Created, createResp.status)
        val topicId = json.parseToJsonElement(createResp.bodyAsText()).jsonObject["id"]!!.jsonPrimitive.content

        val invalidTopicResp = client.post("/api/v2/messages") {
            header(HttpHeaders.Authorization, "Bearer $memberToken")
            contentType(ContentType.Application.Json)
            setBody(v2Body("m_bad_topic", groupId, memberId, topicId = "   "))
        }
        assertEquals(HttpStatusCode.BadRequest, invalidTopicResp.status)
        assertEquals("INVALID_MESSAGE", json.parseToJsonElement(invalidTopicResp.bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content)

        val nonDataResp = client.post("/api/v2/messages") {
            header(HttpHeaders.Authorization, "Bearer $ownerToken")
            contentType(ContentType.Application.Json)
            setBody(v2Body("m_evt_topic", groupId, ownerId, topicId = topicId, kind = "EVENT"))
        }
        assertEquals(HttpStatusCode.BadRequest, nonDataResp.status)
        assertEquals("INVALID_PROTOCOL_MESSAGE", json.parseToJsonElement(nonDataResp.bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content)

        val directResp = client.post("/api/v2/messages") {
            header(HttpHeaders.Authorization, "Bearer $ownerToken")
            contentType(ContentType.Application.Json)
            setBody(v2Body("m_dir_topic", directId, ownerId, topicId = topicId, revision = null))
        }
        assertEquals(HttpStatusCode.BadRequest, directResp.status)
        assertEquals("TOPIC_NOT_GROUP", json.parseToJsonElement(directResp.bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content)

        val channelResp = client.post("/api/v2/messages") {
            header(HttpHeaders.Authorization, "Bearer $ownerToken")
            contentType(ContentType.Application.Json)
            setBody(v2Body("m_ch_topic", channelId, ownerId, topicId = topicId, revision = null))
        }
        assertEquals(HttpStatusCode.BadRequest, channelResp.status)
        assertEquals("TOPIC_NOT_GROUP", json.parseToJsonElement(channelResp.bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content)

        val missingTopicResp = client.post("/api/v2/messages") {
            header(HttpHeaders.Authorization, "Bearer $memberToken")
            contentType(ContentType.Application.Json)
            setBody(v2Body("m_missing_topic", groupId, memberId, topicId = "topic_does_not_exist"))
        }
        assertEquals(HttpStatusCode.NotFound, missingTopicResp.status)
        assertEquals("TOPIC_NOT_FOUND", json.parseToJsonElement(missingTopicResp.bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content)

        wsClient.webSocket(request = {
            url("/ws")
            header(HttpHeaders.Authorization, "Bearer $adminToken")
        }) {
            val registered = withTimeoutOrNull(3_000L) {
                while (ConnectionRegistry.onlineUsers[adminId].isNullOrEmpty()) delay(20)
                true
            }
            assertTrue(registered == true)

            val okBody = v2Body("m_ok_1", groupId, memberId, topicId = topicId, ciphertext = "SECRET-E2EE-TOPIC-PAYLOAD")
            val okResp = client.post("/api/v2/messages") {
                header(HttpHeaders.Authorization, "Bearer $memberToken")
                contentType(ContentType.Application.Json)
                setBody(okBody)
            }
            assertEquals(HttpStatusCode.Accepted, okResp.status, okResp.bodyAsText())
            val okJson = json.parseToJsonElement(okResp.bodyAsText()).jsonObject
            assertEquals(topicId, okJson["topicId"]!!.jsonPrimitive.content)
            assertFalse(okJson["idempotentReplay"]!!.jsonPrimitive.boolean)

            val receivedTypes = mutableListOf<WsMessage>()
            withTimeout(3_000L) {
                while (receivedTypes.none { it.type == "CHAT_TOPICS_CHANGED" }) {
                    val frame = incoming.receive() as Frame.Text
                    receivedTypes += json.decodeFromString(WsMessage.serializer(), frame.readText())
                }
            }
            val topicFrame = receivedTypes.first { it.type == "CHAT_TOPICS_CHANGED" }
            val topicPayload = json.parseToJsonElement(topicFrame.payload).jsonObject
            assertEquals(setOf("chatId"), topicPayload.keys)
            assertEquals(groupId, topicPayload["chatId"]!!.jsonPrimitive.content)
            assertFalse(topicFrame.payload.contains("Ops"))
            assertFalse(topicFrame.payload.contains("SECRET-E2EE-TOPIC-PAYLOAD"))

            val conflictResp = client.post("/api/v2/messages") {
                header(HttpHeaders.Authorization, "Bearer $memberToken")
                contentType(ContentType.Application.Json)
                setBody(v2Body("m_ok_1", groupId, memberId, topicId = null, ciphertext = "SECRET-E2EE-TOPIC-PAYLOAD"))
            }
            assertEquals(HttpStatusCode.Conflict, conflictResp.status)
            assertEquals("MESSAGE_ID_CONFLICT", json.parseToJsonElement(conflictResp.bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content)

            val closeResp = client.put("/api/chats/$groupId/topics/$topicId") {
                header(HttpHeaders.Authorization, "Bearer $ownerToken")
                contentType(ContentType.Application.Json)
                setBody("""{"isClosed":true}""")
            }
            assertEquals(HttpStatusCode.OK, closeResp.status)

            val replayClosedResp = client.post("/api/v2/messages") {
                header(HttpHeaders.Authorization, "Bearer $memberToken")
                contentType(ContentType.Application.Json)
                setBody(okBody)
            }
            assertEquals(HttpStatusCode.Accepted, replayClosedResp.status, replayClosedResp.bodyAsText())
            val replayClosedJson = json.parseToJsonElement(replayClosedResp.bodyAsText()).jsonObject
            assertTrue(replayClosedJson["idempotentReplay"]!!.jsonPrimitive.boolean)
            assertEquals(topicId, replayClosedJson["topicId"]!!.jsonPrimitive.content)

            val memberClosedResp = client.post("/api/v2/messages") {
                header(HttpHeaders.Authorization, "Bearer $memberToken")
                contentType(ContentType.Application.Json)
                setBody(v2Body("m_closed_member", groupId, memberId, topicId = topicId))
            }
            assertEquals(HttpStatusCode.Forbidden, memberClosedResp.status)
            assertEquals("TOPIC_CLOSED", json.parseToJsonElement(memberClosedResp.bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content)

            val adminClosedResp = client.post("/api/v2/messages") {
                header(HttpHeaders.Authorization, "Bearer $adminToken")
                contentType(ContentType.Application.Json)
                setBody(v2Body("m_closed_admin", groupId, adminId, topicId = topicId))
            }
            assertEquals(HttpStatusCode.Accepted, adminClosedResp.status, adminClosedResp.bodyAsText())

            transaction {
                ChatParticipants.update({
                    (ChatParticipants.chatId eq groupId) and (ChatParticipants.userId eq memberId)
                }) { it[mutedUntil] = System.currentTimeMillis() + 60_000L }
            }
            val mutedSendResp = client.post("/api/v2/messages") {
                header(HttpHeaders.Authorization, "Bearer $memberToken")
                contentType(ContentType.Application.Json)
                setBody(v2Body("m_muted_member", groupId, memberId, topicId = topicId))
            }
            assertEquals(HttpStatusCode.Forbidden, mutedSendResp.status)
            assertEquals("SENDER_MUTED", json.parseToJsonElement(mutedSendResp.bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content)

            transaction {
                val existingCount = ChatTopicMessages.selectAll().where { ChatTopicMessages.chatId eq groupId }.count().toInt()
                for (idx in existingCount until ChatTopicRepository.MAX_ASSIGNMENTS_PER_CHAT) {
                    ChatTopicMessages.insert {
                        it[ChatTopicMessages.chatId] = groupId
                        it[ChatTopicMessages.messageId] = "cap_seed_$idx"
                        it[ChatTopicMessages.topicId] = topicId
                        it[assignedBy] = ownerId
                        it[assignedAt] = 1L
                    }
                }
            }
            val capResp = client.post("/api/v2/messages") {
                header(HttpHeaders.Authorization, "Bearer $ownerToken")
                contentType(ContentType.Application.Json)
                setBody(v2Body("m_over_cap", groupId, ownerId, topicId = topicId))
            }
            assertEquals(HttpStatusCode.Conflict, capResp.status)
            assertEquals(
                "TOPIC_ASSIGNMENT_LIMIT_REACHED",
                json.parseToJsonElement(capResp.bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content,
            )

            transaction {
                val messageIds = MessagingV2Messages.selectAll()
                    .where { MessagingV2Messages.conversationId eq groupId }
                    .map { it[MessagingV2Messages.id] }
                    .toSet()
                assertEquals(setOf("m_ok_1", "m_closed_admin"), messageIds)
            }
        }
    }

    @Test
    fun `topic read state syncs per user across devices without leaking to other members and respects mute closed and delete`() = testApplication {
        application { moduleUnderTest() }
        val wsClient = createClient { install(WebSockets) }
        val (ownerId, ownerToken) = client.registerUser("Owner", "topic_read_owner@example.com")
        val (memberId, memberToken) = client.registerUser("Member", "topic_read_member@example.com")
        val (outsiderId, outsiderToken) = client.registerUser("Outsider", "topic_read_outsider@example.com")
        val groupId = "grp_topic_read_1"
        seedChat(
            chatId = groupId,
            chatType = "GROUP",
            isGroup = true,
            members = listOf(
                Triple(ownerId, "OWNER", 0L),
                Triple(memberId, "MEMBER", System.currentTimeMillis() + 60_000L),
            ),
        )
        seedMessage("rm_1", groupId, ownerId, memberId, "SECRET-READ-1")
        seedMessage("rm_2", groupId, ownerId, memberId, "SECRET-READ-2")
        transaction {
            MessagingV2Messages.update({ MessagingV2Messages.id eq "rm_1" }) { it[serverTimestamp] = 1_000L }
            MessagingV2Messages.update({ MessagingV2Messages.id eq "rm_2" }) { it[serverTimestamp] = 2_000L }
        }
        val createResp = client.post("/api/chats/$groupId/topics") {
            header(HttpHeaders.Authorization, "Bearer $ownerToken")
            contentType(ContentType.Application.Json)
            setBody("""{"title":"Roadmap","iconEmoji":"📌"}""")
        }
        assertEquals(HttpStatusCode.Created, createResp.status)
        val topicId = json.parseToJsonElement(createResp.bodyAsText()).jsonObject["id"]!!.jsonPrimitive.content
        listOf("rm_1", "rm_2").forEach { msgId ->
            val assignResp = client.put("/api/chats/$groupId/messages/$msgId/topic") {
                header(HttpHeaders.Authorization, "Bearer $ownerToken")
                contentType(ContentType.Application.Json)
                setBody("""{"topicId":"$topicId"}""")
            }
            assertEquals(HttpStatusCode.OK, assignResp.status)
        }
        val closeResp = client.put("/api/chats/$groupId/topics/$topicId") {
            header(HttpHeaders.Authorization, "Bearer $ownerToken")
            contentType(ContentType.Application.Json)
            setBody("""{"isClosed":true}""")
        }
        assertEquals(HttpStatusCode.OK, closeResp.status)

        val ownerSnapshot = json.parseToJsonElement(
            client.get("/api/chats/$groupId/topics") {
                header(HttpHeaders.Authorization, "Bearer $ownerToken")
            }.bodyAsText(),
        ).jsonObject
        val ownerReadState = ownerSnapshot["readStates"]!!.jsonArray.single().jsonObject
        assertEquals(0, ownerReadState["unreadCount"]!!.jsonPrimitive.content.toInt())

        val memberSnapshot = json.parseToJsonElement(
            client.get("/api/chats/$groupId/topics") {
                header(HttpHeaders.Authorization, "Bearer $memberToken")
            }.bodyAsText(),
        ).jsonObject
        val memberAssignment = memberSnapshot["assignments"]!!.jsonArray.first().jsonObject
        assertEquals(ownerId, memberAssignment["senderUserId"]!!.jsonPrimitive.content)
        val memberReadState = memberSnapshot["readStates"]!!.jsonArray.single().jsonObject
        assertEquals(2, memberReadState["unreadCount"]!!.jsonPrimitive.content.toInt())
        assertEquals("rm_1", memberReadState["firstUnreadMessageId"]!!.jsonPrimitive.content)
        assertFalse(memberSnapshot.toString().contains("SECRET-READ-1"))

        val outsiderResp = client.put("/api/chats/$groupId/topics/$topicId/read") {
            header(HttpHeaders.Authorization, "Bearer $outsiderToken")
            contentType(ContentType.Application.Json)
            setBody("""{"lastReadMessageId":"rm_1"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, outsiderResp.status)

        wsClient.webSocket(request = {
            url("/ws")
            header(HttpHeaders.Authorization, "Bearer $memberToken")
        }) {
            val memberIncoming = incoming
            wsClient.webSocket(request = {
                url("/ws")
                header(HttpHeaders.Authorization, "Bearer $ownerToken")
            }) {
                val ownerIncoming = incoming
                val registered = withTimeoutOrNull(3_000L) {
                    while (
                        ConnectionRegistry.onlineUsers[memberId].isNullOrEmpty() ||
                        ConnectionRegistry.onlineUsers[ownerId].isNullOrEmpty()
                    ) {
                        delay(20)
                    }
                    true
                }
                assertTrue(registered == true)

                val partialReadResp = client.put("/api/chats/$groupId/topics/$topicId/read") {
                    header(HttpHeaders.Authorization, "Bearer $memberToken")
                    contentType(ContentType.Application.Json)
                    setBody("""{"lastReadMessageId":"rm_1"}""")
                }
                assertEquals(HttpStatusCode.OK, partialReadResp.status, partialReadResp.bodyAsText())
                val partialJson = json.parseToJsonElement(partialReadResp.bodyAsText()).jsonObject
                assertTrue(partialJson["changed"]!!.jsonPrimitive.boolean)
                val partialState = partialJson["readState"]!!.jsonObject
                assertEquals("rm_1", partialState["lastReadMessageId"]!!.jsonPrimitive.content)
                assertEquals(1, partialState["unreadCount"]!!.jsonPrimitive.content.toInt())
                assertEquals("rm_2", partialState["firstUnreadMessageId"]!!.jsonPrimitive.content)

                val readFrame = withTimeout(3_000L) {
                    var matched: WsMessage? = null
                    while (matched == null) {
                        val text = (memberIncoming.receive() as? Frame.Text)?.readText() ?: continue
                        val msg = json.decodeFromString(WsMessage.serializer(), text)
                        if (msg.type == "CHAT_TOPIC_READ_CHANGED") {
                            matched = msg
                        }
                    }
                    matched
                }
                val readPayload = json.parseToJsonElement(readFrame.payload).jsonObject
                assertEquals(groupId, readPayload["chatId"]!!.jsonPrimitive.content)
                assertEquals(topicId, readPayload["topicId"]!!.jsonPrimitive.content)
                assertEquals("rm_1", readPayload["lastReadMessageId"]!!.jsonPrimitive.content)
                assertEquals(1, readPayload["unreadCount"]!!.jsonPrimitive.content.toInt())
                assertEquals("rm_2", readPayload["firstUnreadMessageId"]!!.jsonPrimitive.content)
                assertFalse(readFrame.payload.contains("Roadmap"))
                assertFalse(readFrame.payload.contains("SECRET-READ"))

                val ownerLeaked = withTimeoutOrNull(300L) {
                    while (true) {
                        val text = (ownerIncoming.receive() as? Frame.Text)?.readText() ?: continue
                        val msg = json.decodeFromString(WsMessage.serializer(), text)
                        if (msg.type == "CHAT_TOPIC_READ_CHANGED") return@withTimeoutOrNull true
                    }
                }
                assertTrue(ownerLeaked != true, "other group members must never receive CHAT_TOPIC_READ_CHANGED")
            }
        }

        val advanceToRm2Resp = client.put("/api/chats/$groupId/topics/$topicId/read") {
            header(HttpHeaders.Authorization, "Bearer $memberToken")
            contentType(ContentType.Application.Json)
            setBody("""{"lastReadMessageId":"rm_2"}""")
        }
        assertEquals(HttpStatusCode.OK, advanceToRm2Resp.status)

        val unreadResp = client.put("/api/chats/$groupId/topics/$topicId/read") {
            header(HttpHeaders.Authorization, "Bearer $memberToken")
            contentType(ContentType.Application.Json)
            setBody("""{"markedUnread":true}""")
        }
        assertEquals(HttpStatusCode.OK, unreadResp.status)
        val unreadState = json.parseToJsonElement(unreadResp.bodyAsText()).jsonObject["readState"]!!.jsonObject
        assertTrue(unreadState["markedUnread"]!!.jsonPrimitive.boolean)
        assertEquals("rm_2", unreadState["lastReadMessageId"]!!.jsonPrimitive.content)
        assertEquals(0, unreadState["unreadCount"]!!.jsonPrimitive.content.toInt())

        val staleReadResp = client.put("/api/chats/$groupId/topics/$topicId/read") {
            header(HttpHeaders.Authorization, "Bearer $memberToken")
            contentType(ContentType.Application.Json)
            setBody("""{"lastReadMessageId":"rm_1"}""")
        }
        assertEquals(HttpStatusCode.OK, staleReadResp.status)
        val staleReadJson = json.parseToJsonElement(staleReadResp.bodyAsText()).jsonObject
        assertEquals("rm_2", staleReadJson["readState"]!!.jsonObject["lastReadMessageId"]!!.jsonPrimitive.content)
        assertTrue(staleReadJson["readState"]!!.jsonObject["markedUnread"]!!.jsonPrimitive.boolean)
        assertFalse(staleReadJson["changed"]!!.jsonPrimitive.boolean)

        val markAllResp = client.post("/api/chats/$groupId/topics/read") {
            header(HttpHeaders.Authorization, "Bearer $memberToken")
        }
        assertEquals(HttpStatusCode.OK, markAllResp.status)
        val markAllJson = json.parseToJsonElement(markAllResp.bodyAsText()).jsonObject
        assertEquals(1, markAllJson["changedCount"]!!.jsonPrimitive.content.toInt())
        val clearedState = markAllJson["readStates"]!!.jsonArray.single().jsonObject
        assertEquals("rm_2", clearedState["lastReadMessageId"]!!.jsonPrimitive.content)
        assertEquals(0, clearedState["unreadCount"]!!.jsonPrimitive.content.toInt())
        assertFalse(clearedState["markedUnread"]!!.jsonPrimitive.boolean)

        val markAllReplayResp = client.post("/api/chats/$groupId/topics/read") {
            header(HttpHeaders.Authorization, "Bearer $memberToken")
        }
        assertEquals(0, json.parseToJsonElement(markAllReplayResp.bodyAsText()).jsonObject["changedCount"]!!.jsonPrimitive.content.toInt())

        val missingMsgResp = client.put("/api/chats/$groupId/topics/$topicId/read") {
            header(HttpHeaders.Authorization, "Bearer $memberToken")
            contentType(ContentType.Application.Json)
            setBody("""{"lastReadMessageId":"does_not_exist"}""")
        }
        assertEquals(HttpStatusCode.NotFound, missingMsgResp.status)
        assertEquals("MESSAGE_NOT_FOUND", json.parseToJsonElement(missingMsgResp.bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content)

        val deleteResp = client.delete("/api/chats/$groupId/topics/$topicId") {
            header(HttpHeaders.Authorization, "Bearer $ownerToken")
        }
        assertEquals(HttpStatusCode.OK, deleteResp.status)
        transaction {
            assertEquals(
                0L,
                ChatTopicReadStates.selectAll().where { ChatTopicReadStates.chatId eq groupId }.count(),
            )
        }
    }

    @Test
    fun `sending v2 topic message advances sender own read state without leaving unread`() = testApplication {
        application { moduleUnderTest() }
        val (ownerId, ownerToken) = client.registerUser("Owner", "topic_send_read_o@example.com")
        val (memberId, memberToken) = client.registerUser("Member", "topic_send_read_m@example.com")
        val groupId = "grp_topic_send_read_1"
        seedChat(
            chatId = groupId,
            chatType = "GROUP",
            isGroup = true,
            members = listOf(
                Triple(ownerId, "OWNER", 0L),
                Triple(memberId, "MEMBER", 0L),
            ),
        )
        transaction {
            listOf(ownerId to 1, memberId to 1).forEach { (uid, devId) ->
                SignalDevices.insert {
                    it[userId] = uid
                    it[deviceId] = devId
                    it[deviceName] = "$uid-$devId"
                    it[status] = "CONFIRMED"
                    it[confirmedAt] = 1L
                    it[confirmedByDeviceId] = devId
                    it[createdAt] = 1L
                    it[lastSeenAt] = 1L
                }
                listOf("identity_key", "registration_id", "signed_pre_key", "signed_pre_key_signature").forEach { kt ->
                    SignalKeys.insert {
                        it[id] = "$uid-$devId-$kt"
                        it[userId] = uid
                        it[deviceId] = devId
                        it[keyType] = kt
                        it[keyData] = "k"
                        it[createdAt] = 1L
                    }
                }
                AuthSessions.update({ AuthSessions.userId eq uid }) {
                    it[signalDeviceId] = devId
                }
            }
        }
        val memberRevision = transaction {
            Chats.selectAll().where { Chats.id eq groupId }.single()[Chats.memberRevision]
        }
        val createResp = client.post("/api/chats/$groupId/topics") {
            header(HttpHeaders.Authorization, "Bearer $ownerToken")
            contentType(ContentType.Application.Json)
            setBody("""{"title":"Sync","iconEmoji":"💬"}""")
        }
        val topicId = json.parseToJsonElement(createResp.bodyAsText()).jsonObject["id"]!!.jsonPrimitive.content

        val markUnreadResp = client.put("/api/chats/$groupId/topics/$topicId/read") {
            header(HttpHeaders.Authorization, "Bearer $ownerToken")
            contentType(ContentType.Application.Json)
            setBody("""{"markedUnread":true}""")
        }
        assertEquals(HttpStatusCode.OK, markUnreadResp.status)

        val sendResp = client.post("/api/v2/messages") {
            header(HttpHeaders.Authorization, "Bearer $ownerToken")
            contentType(ContentType.Application.Json)
            setBody(
                """{"id":"m_own_topic_1","conversationId":"$groupId","kind":"DATA","clientTimestamp":1000,"groupRevision":$memberRevision,"attachmentIds":[],"topicId":"$topicId","envelopes":[{"recipientUserId":"$memberId","recipientDeviceId":1,"ciphertextType":"SENDER_KEY","ciphertext":"OPAQUE-OWN-TOPIC"}]}""",
            )
        }
        assertEquals(HttpStatusCode.Accepted, sendResp.status, sendResp.bodyAsText())

        val ownerSnapshot = json.parseToJsonElement(
            client.get("/api/chats/$groupId/topics") {
                header(HttpHeaders.Authorization, "Bearer $ownerToken")
            }.bodyAsText(),
        ).jsonObject
        val ownerReadState = ownerSnapshot["readStates"]!!.jsonArray.single().jsonObject
        assertEquals("m_own_topic_1", ownerReadState["lastReadMessageId"]!!.jsonPrimitive.content)
        assertFalse(ownerReadState["markedUnread"]!!.jsonPrimitive.boolean)
        assertEquals(0, ownerReadState["unreadCount"]!!.jsonPrimitive.content.toInt())

        val memberSnapshot = json.parseToJsonElement(
            client.get("/api/chats/$groupId/topics") {
                header(HttpHeaders.Authorization, "Bearer $memberToken")
            }.bodyAsText(),
        ).jsonObject
        val memberReadState = memberSnapshot["readStates"]!!.jsonArray.single().jsonObject
        assertEquals(1, memberReadState["unreadCount"]!!.jsonPrimitive.content.toInt())
        assertEquals("m_own_topic_1", memberReadState["firstUnreadMessageId"]!!.jsonPrimitive.content)
    }

    private companion object {
        val counter = AtomicInteger()
    }
}
