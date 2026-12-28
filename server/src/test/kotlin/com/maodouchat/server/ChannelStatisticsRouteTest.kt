package com.maodouchat.server

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.ChannelDiscussionLinks
import com.maodouchat.server.db.ChannelMessageViews
import com.maodouchat.server.db.ChannelPostComments
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.MessagingV2Envelopes
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.ServiceMessageReactions
import com.maodouchat.server.db.ServiceMessages
import com.maodouchat.server.db.StarMessages
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.model.ChatType
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureRouting
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureSockets
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.ChannelStatisticsRepository
import com.maodouchat.server.repository.ChannelStatisticsResult
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.SignalingRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.createDefaultUsers
import com.maodouchat.server.service.AiGateway
import com.maodouchat.server.service.CallInviteRateLimiter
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
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.transaction
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChannelStatisticsRouteTest {

    private val json = Json { ignoreUnknownKeys = true }
    private val dayMs = 86_400_000L

    private fun Application.moduleUnderTest() {
        System.setProperty(
            "DATABASE_URL",
            "jdbc:h2:mem:channel-stats-route-${counter.incrementAndGet()};DB_CLOSE_DELAY=-1",
        )
        System.setProperty("DATABASE_DRIVER", "org.h2.Driver")
        System.setProperty("JWT_SECRET", "test-secret-12345678901234567890")
        System.setProperty("SEED_DEMO_USERS", "true")
        System.setProperty("AUTH_RATE_LIMIT_PER_MINUTE", "1000")
        Database.connect(ServerConfig.databaseUrl, driver = ServerConfig.databaseDriver)
        initDatabase()
        val userRepo = UserRepository()
        val postRepo = PostRepository()
        userRepo.createDefaultUsers()
        configureAuthentication()
        configureSerialization()
        configureStatusPages()
        val signalingRepo = SignalingRepository()
        val callInviteRateLimiter = CallInviteRateLimiter()
        configureSockets(userRepo, signalingRepo = signalingRepo, callInviteRateLimiter = callInviteRateLimiter)
        configureRouting(
            userRepo,
            postRepo,
            ChannelStatsTestAiGateway,
            signalingRepo = signalingRepo,
            callInviteRateLimiter = callInviteRateLimiter,
        )
    }

    private fun extractToken(body: String): String =
        (json.parseToJsonElement(body) as JsonObject)["token"]!!.jsonPrimitive.content

    private suspend fun io.ktor.client.HttpClient.login(email: String): String = extractToken(
        post("/api/auth/login") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"$email","password":"password123"}""")
        }.bodyAsText(),
    )

    private fun seedChannelAndGroup(nowMs: Long = Instant.parse("2026-12-27T12:00:00Z").toEpochMilli()) {
        transaction {
            Chats.insert {
                it[id] = "ch_empty"
                it[isGroup] = true
                it[chatType] = ChatType.CHANNEL
                it[groupName] = "Empty Channel"
            }
            ChatParticipants.insert {
                it[chatId] = "ch_empty"
                it[userId] = "u2"
                it[role] = "OWNER"
                it[joinedAt] = nowMs
            }
            ChatParticipants.insert {
                it[chatId] = "ch_empty"
                it[userId] = "u3"
                it[role] = "MEMBER"
                it[joinedAt] = nowMs
            }

            Chats.insert {
                it[id] = "grp_1"
                it[isGroup] = true
                it[chatType] = ChatType.GROUP
                it[groupName] = "Regular Group"
            }
            ChatParticipants.insert {
                it[chatId] = "grp_1"
                it[userId] = "u2"
                it[role] = "OWNER"
                it[joinedAt] = nowMs
            }

            Chats.insert {
                it[id] = "ch_main"
                it[isGroup] = true
                it[chatType] = ChatType.CHANNEL
                it[groupName] = "Main Channel"
            }
            ChatParticipants.insert {
                it[chatId] = "ch_main"
                it[userId] = "u2"
                it[role] = "OWNER"
                it[joinedAt] = nowMs
            }
            ChatParticipants.insert {
                it[chatId] = "ch_main"
                it[userId] = "u3"
                it[role] = "ADMIN"
                it[joinedAt] = nowMs
            }
            ChatParticipants.insert {
                it[chatId] = "ch_main"
                it[userId] = "u4"
                it[role] = "MEMBER"
                it[joinedAt] = nowMs
            }
            ChatParticipants.insert {
                it[chatId] = "ch_main"
                it[userId] = "u1"
                it[role] = "MEMBER"
                it[joinedAt] = nowMs
            }

            ChannelDiscussionLinks.insert {
                it[channelId] = "ch_main"
                it[groupId] = "grp_1"
                it[boundBy] = "u2"
                it[boundAt] = nowMs
            }
        }
    }

    private fun insertV2Message(
        messageId: String,
        chatId: String,
        senderId: String,
        kind: String,
        recordClass: String,
        timestamp: Long,
    ) {
        MessagingV2Messages.insert {
            it[id] = messageId
            it[conversationId] = chatId
            it[senderUserId] = senderId
            it[senderDeviceId] = 1
            it[MessagingV2Messages.kind] = kind
            it[MessagingV2Messages.recordClass] = recordClass
            it[clientTimestamp] = timestamp
            it[serverTimestamp] = timestamp
            it[requestDigest] = messageId.padEnd(64, 'a').take(64)
        }
    }

    private fun insertView(chatId: String, messageId: String, viewerId: String, viewedAt: Long) {
        ChannelMessageViews.insert {
            it[ChannelMessageViews.chatId] = chatId
            it[ChannelMessageViews.messageId] = messageId
            it[ChannelMessageViews.viewerId] = viewerId
            it[ChannelMessageViews.viewedAt] = viewedAt
        }
    }

    @Test
    fun `stats endpoint enforces auth, membership, chat type, and timezone validation`() = testApplication {
        application {
            moduleUnderTest()
            seedChannelAndGroup()
        }

        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/channels/ch_main/stats").status)

        val aliceToken = client.login("alice@example.com")
        val elenaToken = client.login("elena@example.com")

        val missing = client.get("/api/channels/ch_missing/stats") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.NotFound, missing.status)
        assertEquals("CHANNEL_NOT_FOUND", json.parseToJsonElement(missing.bodyAsText()).jsonObject["code"]?.jsonPrimitive?.content)

        val nonMemberChannel = client.get("/api/channels/ch_empty/stats") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
        }
        assertEquals(HttpStatusCode.Forbidden, nonMemberChannel.status)
        assertEquals("CHANNEL_NOT_MEMBER", json.parseToJsonElement(nonMemberChannel.bodyAsText()).jsonObject["code"]?.jsonPrimitive?.content)

        val nonMemberGroup = client.get("/api/channels/grp_1/stats") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
        }
        assertEquals(HttpStatusCode.Forbidden, nonMemberGroup.status)
        assertEquals("CHANNEL_NOT_MEMBER", json.parseToJsonElement(nonMemberGroup.bodyAsText()).jsonObject["code"]?.jsonPrimitive?.content)

        val memberGroup = client.get("/api/channels/grp_1/stats") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.BadRequest, memberGroup.status)
        assertEquals("NOT_A_CHANNEL", json.parseToJsonElement(memberGroup.bodyAsText()).jsonObject["code"]?.jsonPrimitive?.content)

        val invalidTz = client.get("/api/channels/ch_main/stats?timezone=Mars/Olympus_Mons") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.BadRequest, invalidTz.status)
        assertEquals("INVALID_TIMEZONE", json.parseToJsonElement(invalidTz.bodyAsText()).jsonObject["code"]?.jsonPrimitive?.content)

        val emptyResp = client.get("/api/channels/ch_empty/stats?timezone=UTC") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.OK, emptyResp.status, emptyResp.bodyAsText())
        val emptyJson = json.parseToJsonElement(emptyResp.bodyAsText()).jsonObject
        assertEquals(2, emptyJson["subscriberCount"]!!.jsonPrimitive.int)
        assertEquals(1, emptyJson["adminCount"]!!.jsonPrimitive.int)
        assertFalse(emptyJson["discussionBound"]!!.jsonPrimitive.boolean)
        assertEquals(0, emptyJson["totalPosts"]!!.jsonPrimitive.int)
        assertEquals(14, emptyJson["dailyActivity14d"]!!.jsonArray.size)
        assertNull(emptyJson["averageViewsPerPost"]?.let { if (it.toString() == "null") null else it })
        assertNull(emptyJson["maxViews"]?.let { if (it.toString() == "null") null else it })
        assertNull(emptyJson["reachPercent"]?.let { if (it.toString() == "null") null else it })
        assertTrue(emptyJson["topPosts"]!!.jsonArray.isEmpty())

        val subscriberResp = client.get("/api/channels/ch_main/stats?timezone=Asia/Shanghai") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
        }
        assertEquals(HttpStatusCode.OK, subscriberResp.status, subscriberResp.bodyAsText())
        val subscriberJson = json.parseToJsonElement(subscriberResp.bodyAsText()).jsonObject
        assertEquals("Asia/Shanghai", subscriberJson["timezone"]!!.jsonPrimitive.content)
        assertEquals(4, subscriberJson["subscriberCount"]!!.jsonPrimitive.int)
        assertEquals(2, subscriberJson["adminCount"]!!.jsonPrimitive.int)
        assertTrue(subscriberJson["discussionBound"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun `stats endpoint enforces rate limiting with RATE_LIMITED`() = testApplication {
        application {
            moduleUnderTest()
            seedChannelAndGroup()
        }
        val aliceToken = client.login("alice@example.com")
        repeat(120) {
            val response = client.get("/api/channels/ch_empty/stats") {
                header(HttpHeaders.Authorization, "Bearer $aliceToken")
            }
            assertEquals(HttpStatusCode.OK, response.status, "request #$it")
        }
        val limited = client.get("/api/channels/ch_main/stats") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.TooManyRequests, limited.status)
        assertEquals("RATE_LIMITED", json.parseToJsonElement(limited.bodyAsText()).jsonObject["code"]?.jsonPrimitive?.content)
    }

    @Test
    fun `repository aggregates authoritative posts and views while respecting E2EE and deletion boundaries`() = runBlocking {
        val nowMs = Instant.parse("2026-12-27T18:00:00Z").toEpochMilli()
        Database.connect(
            "jdbc:h2:mem:channel-stats-repo-${counter.incrementAndGet()};DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver",
        )
        initDatabase()
        UserRepository().createDefaultUsers()
        seedChannelAndGroup(nowMs)

        transaction {
            insertV2Message("e2ee_recent_1", "ch_main", "u2", "DATA", "MESSAGE", nowMs - dayMs)
            MessagingV2Envelopes.insert {
                it[id] = "env_secret"
                it[messageId] = "e2ee_recent_1"
                it[recipientUserId] = "u3"
                it[recipientDeviceId] = 1
                it[ciphertextType] = "SENDER_KEY"
                it[ciphertext] = "SECRET_CIPHERTEXT_MUST_NOT_LEAK"
                it[serverTimestamp] = nowMs - dayMs
            }
            insertV2Message("e2ee_recent_2", "ch_main", "u2", "DATA", "MESSAGE", nowMs - 2 * dayMs)
            insertV2Message("e2ee_prev_7d", "ch_main", "u3", "DATA", "MESSAGE", nowMs - 9 * dayMs)
            insertV2Message("e2ee_old_40d", "ch_main", "u2", "DATA", "MESSAGE", nowMs - 40 * dayMs)
            insertV2Message("evt_ignored", "ch_main", "u2", "DATA", "EVENT", nowMs - 1_000L)
            insertV2Message("int_sk_dist", "ch_main", "u2", "SK_DIST", "INTERNAL", nowMs - 1_000L)

            insertV2Message("bot_active_dual", "ch_main", "u2", "SERVICE", "MESSAGE", nowMs - 3 * dayMs)
            ServiceMessages.insert {
                it[id] = "bot_active_dual"
                it[chatId] = "ch_main"
                it[senderId] = "u2"
                it[content] = "BOT_PLAINTEXT_MUST_NOT_LEAK"
                it[type] = "TEXT"
                it[timestamp] = nowMs - 3 * dayMs
            }
            insertV2Message("bot_deleted", "ch_main", "u2", "SERVICE", "MESSAGE", nowMs - 1_000L)
            ServiceMessages.insert {
                it[id] = "bot_deleted"
                it[chatId] = "ch_main"
                it[senderId] = "u2"
                it[content] = "DELETED_BOT_POST"
                it[type] = "TEXT"
                it[timestamp] = nowMs - 1_000L
                it[deletedAt] = nowMs
            }
            insertV2Message("bot_system", "ch_main", "u2", "SERVICE", "MESSAGE", nowMs - 1_000L)
            ServiceMessages.insert {
                it[id] = "bot_system"
                it[chatId] = "ch_main"
                it[senderId] = "u2"
                it[content] = "SYSTEM_EVENT"
                it[type] = "SYSTEM"
                it[timestamp] = nowMs - 1_000L
            }
            ServiceMessages.insert {
                it[id] = "bot_legacy_only"
                it[chatId] = "ch_main"
                it[senderId] = "u2"
                it[content] = "LEGACY_BOT_POST"
                it[type] = "TEXT"
                it[timestamp] = nowMs - 10 * dayMs
            }

            StarMessages.insert {
                it[userId] = "u2"
                it[messageId] = "e2ee_recent_1"
                it[starredAt] = nowMs
            }
            ServiceMessageReactions.insert {
                it[messageId] = "bot_active_dual"
                it[botUserId] = "u2"
                it[emoji] = "🔥"
                it[reactedAt] = nowMs
            }
            ChannelPostComments.insert {
                it[id] = "cmt_secret"
                it[channelId] = "ch_main"
                it[postId] = "e2ee_recent_1"
                it[authorId] = "u2"
                it[content] = "PRIVATE_DISCUSSION_COMMENT"
                it[createdAt] = nowMs
            }

            insertView("ch_main", "e2ee_recent_1", "u2", nowMs)
            insertView("ch_main", "e2ee_recent_1", "u3", nowMs)
            insertView("ch_main", "e2ee_recent_1", "u4", nowMs)
            insertView("ch_main", "e2ee_recent_2", "u2", nowMs)
            insertView("ch_main", "bot_active_dual", "u2", nowMs)
            insertView("ch_main", "bot_active_dual", "u3", nowMs)
            insertView("ch_main", "bot_deleted", "u2", nowMs)
            insertView("ch_main", "bot_system", "u2", nowMs)
            insertView("ch_main", "evt_ignored", "u2", nowMs)
        }

        val repo = ChannelStatisticsRepository()
        val utcResult = repo.getStats("ch_main", "u4", ZoneId.of("UTC"), nowMs) as ChannelStatisticsResult.Ok
        val stats = utcResult.stats

        assertEquals(4, stats.subscriberCount)
        assertEquals(2, stats.adminCount)
        assertTrue(stats.discussionBound)
        assertEquals(6, stats.totalPosts)
        assertEquals(3, stats.postsLast7Days)
        assertEquals(2, stats.postsPrevious7Days)
        assertEquals(5, stats.postsLast30Days)
        assertEquals(50, stats.postTrendPercent)
        assertEquals(6, stats.viewCountPosts)
        assertEquals(6L, stats.totalViews)
        assertEquals(1L, stats.averageViewsPerPost)
        assertEquals(3L, stats.maxViews)
        assertEquals(25.0, stats.reachPercent)
        assertEquals(5, stats.topPosts.size)
        assertEquals("e2ee_recent_1", stats.topPosts[0].messageId)
        assertEquals(3L, stats.topPosts[0].viewCount)
        assertEquals("bot_active_dual", stats.topPosts[1].messageId)
        assertEquals(2L, stats.topPosts[1].viewCount)

        val shanghaiResult = repo.getStats("ch_main", "u4", ZoneId.of("Asia/Shanghai"), nowMs) as ChannelStatisticsResult.Ok
        assertEquals("2026-12-28", shanghaiResult.stats.dailyActivity14d.last().date)
        assertEquals("2026-12-27", stats.dailyActivity14d.last().date)

        val serialized = json.encodeToString(com.maodouchat.server.repository.ChannelStatisticsResponse.serializer(), stats)
        assertFalse(serialized.contains("SECRET_CIPHERTEXT_MUST_NOT_LEAK"))
        assertFalse(serialized.contains("BOT_PLAINTEXT_MUST_NOT_LEAK"))
        assertFalse(serialized.contains("PRIVATE_DISCUSSION_COMMENT"))
        assertFalse(serialized.contains("viewerId"))
        assertFalse(serialized.contains("topEmojis"))
        assertFalse(serialized.contains("starredPosts"))
        assertFalse(serialized.contains("totalReplies"))
    }

    private companion object {
        val counter = AtomicInteger()
    }
}

private object ChannelStatsTestAiGateway : AiGateway {
    override val model: String = "test-model"
}
