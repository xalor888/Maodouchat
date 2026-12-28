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
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.model.ChatType
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureRouting
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureSockets
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.ChannelStatisticsRepository
import com.maodouchat.server.repository.ChannelStatisticsResult
import com.maodouchat.server.repository.ChannelStatsDailyPointResponse
import com.maodouchat.server.repository.ChannelStatsTopPostResponse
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
import org.jetbrains.exposed.sql.DatabaseConfig
import org.jetbrains.exposed.sql.SqlLogger
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.batchInsert
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.statements.StatementContext
import org.jetbrains.exposed.sql.transactions.transaction
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChannelStatisticsRouteTest {

    private class SqlCapture : SqlLogger {
        val statements = mutableListOf<String>()
        override fun log(context: StatementContext, transaction: Transaction) {
            statements += context.sql(transaction)
        }
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val dayMs = 86_400_000L
    private val dayLabelFormatter = DateTimeFormatter.ofPattern("MM/dd", Locale.US)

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

    @Test
    fun `repository preserves boundaries, service exclusions, dual-write precedence, tie-breaks, and DST zones`() = runBlocking {
        listOf("", ";MODE=PostgreSQL").forEach { modeSuffix ->
            val capture = SqlCapture()
            val nowMs = Instant.parse("2026-11-02T05:30:00Z").toEpochMilli()
            Database.connect(
                "jdbc:h2:mem:channel-stats-edge-${counter.incrementAndGet()}$modeSuffix;DB_CLOSE_DELAY=-1",
                driver = "org.h2.Driver",
                databaseConfig = DatabaseConfig { sqlLogger = capture },
            )
            initDatabase()
            UserRepository().createDefaultUsers()
            seedChannelAndGroup(nowMs)

            transaction {
                Chats.insert {
                    it[id] = "ch_other"
                    it[isGroup] = true
                    it[chatType] = ChatType.CHANNEL
                    it[groupName] = "Other Channel"
                }
                ChatParticipants.insert {
                    it[chatId] = "ch_other"
                    it[userId] = "u2"
                    it[role] = "OWNER"
                    it[joinedAt] = nowMs
                }

                insertV2Message("b_now", "ch_main", "u2", "DATA", "MESSAGE", nowMs)
                insertV2Message("b_start7d", "ch_main", "u2", "DATA", "MESSAGE", nowMs - 7 * dayMs)
                insertV2Message("b_before7d", "ch_main", "u2", "DATA", "MESSAGE", nowMs - 7 * dayMs - 1L)
                insertV2Message("b_start14d", "ch_main", "u2", "DATA", "MESSAGE", nowMs - 14 * dayMs)
                insertV2Message("b_before14d", "ch_main", "u2", "DATA", "MESSAGE", nowMs - 14 * dayMs - 1L)
                insertV2Message("b_start30d", "ch_main", "u2", "DATA", "MESSAGE", nowMs - 30 * dayMs)
                insertV2Message("b_before30d", "ch_main", "u2", "DATA", "MESSAGE", nowMs - 30 * dayMs - 1L)
                insertV2Message("b_future_same_day", "ch_main", "u2", "DATA", "MESSAGE", nowMs + 1_000L)

                insertV2Message("   ", "ch_main", "u2", "DATA", "MESSAGE", nowMs)
                ServiceMessages.insert {
                    it[id] = "\t\n"
                    it[chatId] = "ch_main"
                    it[senderId] = "u2"
                    it[content] = "BLANK_ID"
                    it[type] = "TEXT"
                    it[timestamp] = nowMs
                }

                insertV2Message("svc_deleted_override", "ch_main", "u2", "SERVICE", "MESSAGE", nowMs - 3_600_000L)
                ServiceMessages.insert {
                    it[id] = "svc_deleted_override"
                    it[chatId] = "ch_main"
                    it[senderId] = "u2"
                    it[content] = "OLD_DELETE"
                    it[type] = "TEXT"
                    it[timestamp] = nowMs - 60 * dayMs
                    it[deletedAt] = nowMs - 59 * dayMs
                }
                insertV2Message("svc_system_ws", "ch_main", "u2", "SERVICE", "MESSAGE", nowMs - 1_000L)
                ServiceMessages.insert {
                    it[id] = "svc_system_ws"
                    it[chatId] = "ch_main"
                    it[senderId] = "u2"
                    it[content] = "SYS"
                    it[type] = " system "
                    it[timestamp] = nowMs - 1_000L
                }
                insertV2Message("svc_sk_dist_ws", "ch_main", "u2", "SERVICE", "MESSAGE", nowMs - 1_000L)
                ServiceMessages.insert {
                    it[id] = "svc_sk_dist_ws"
                    it[chatId] = "ch_main"
                    it[senderId] = "u2"
                    it[content] = "SK"
                    it[type] = "\tsk_dist\r\n"
                    it[timestamp] = nowMs - 1_000L
                }
                insertV2Message("svc_revoked_mixed", "ch_main", "u2", "SERVICE", "MESSAGE", nowMs - 1_000L)
                ServiceMessages.insert {
                    it[id] = "svc_revoked_mixed"
                    it[chatId] = "ch_main"
                    it[senderId] = "u2"
                    it[content] = "REVOKED"
                    it[type] = "Revoked"
                    it[timestamp] = nowMs - 1_000L
                }

                insertV2Message("dual_v2_recent", "ch_main", "u2", "SERVICE", "MESSAGE", nowMs - 2 * dayMs)
                ServiceMessages.insert {
                    it[id] = "dual_v2_recent"
                    it[chatId] = "ch_main"
                    it[senderId] = "u2"
                    it[content] = "DUAL_RECENT"
                    it[type] = "TEXT"
                    it[timestamp] = nowMs - 20 * dayMs
                }
                insertV2Message("dual_v2_old", "ch_main", "u2", "SERVICE", "MESSAGE", nowMs - 20 * dayMs)
                ServiceMessages.insert {
                    it[id] = "dual_v2_old"
                    it[chatId] = "ch_main"
                    it[senderId] = "u2"
                    it[content] = "DUAL_OLD"
                    it[type] = "TEXT"
                    it[timestamp] = nowMs - 2 * dayMs
                }
                insertV2Message("dual_event_service", "ch_main", "u2", "SERVICE", "EVENT", nowMs - 25 * dayMs)
                ServiceMessages.insert {
                    it[id] = "dual_event_service"
                    it[chatId] = "ch_main"
                    it[senderId] = "u2"
                    it[content] = "EVENT_SHADOW"
                    it[type] = "TEXT"
                    it[timestamp] = nowMs - 3 * dayMs
                }

                insertV2Message("dst_fallback_early", "ch_main", "u2", "DATA", "MESSAGE", Instant.parse("2026-11-01T04:30:00Z").toEpochMilli())
                insertV2Message("dst_fallback_late", "ch_main", "u2", "DATA", "MESSAGE", Instant.parse("2026-11-02T04:30:00Z").toEpochMilli())
                insertV2Message("other_channel_post", "ch_other", "u2", "DATA", "MESSAGE", nowMs)

                insertView("ch_main", "b_now", "u2", nowMs)
                insertView("ch_main", "b_now", "u3", nowMs)
                insertView("ch_main", "b_future_same_day", "u2", nowMs)
                insertView("ch_main", "svc_deleted_override", "u2", nowMs)
                insertView("ch_main", "svc_system_ws", "u2", nowMs)
                insertView("ch_main", "svc_sk_dist_ws", "u2", nowMs)
                insertView("ch_main", "svc_revoked_mixed", "u2", nowMs)
                insertView("ch_other", "b_start7d", "u2", nowMs)
                insertView("ch_other", "other_channel_post", "u2", nowMs)

                insertV2Message("zero_view_a", "ch_empty", "u2", "DATA", "MESSAGE", nowMs - 1_000L)
                insertV2Message("zero_view_b", "ch_empty", "u2", "DATA", "MESSAGE", nowMs - 1_000L)
                insertV2Message("zero_view_c", "ch_empty", "u2", "DATA", "MESSAGE", nowMs - 2_000L)
                insertV2Message("zero_view_d", "ch_empty", "u2", "DATA", "MESSAGE", nowMs - 3_000L)
                insertV2Message("zero_view_e", "ch_empty", "u2", "DATA", "MESSAGE", nowMs - 4_000L)
                insertV2Message("zero_view_f", "ch_empty", "u2", "DATA", "MESSAGE", nowMs - 5_000L)
                insertView("ch_empty", "orphan_deleted", "u2", nowMs)
            }

            val expectedPosts = mapOf(
                "b_now" to nowMs,
                "b_start7d" to nowMs - 7 * dayMs,
                "b_before7d" to nowMs - 7 * dayMs - 1L,
                "b_start14d" to nowMs - 14 * dayMs,
                "b_before14d" to nowMs - 14 * dayMs - 1L,
                "b_start30d" to nowMs - 30 * dayMs,
                "b_before30d" to nowMs - 30 * dayMs - 1L,
                "b_future_same_day" to nowMs + 1_000L,
                "dual_v2_recent" to nowMs - 2 * dayMs,
                "dual_v2_old" to nowMs - 20 * dayMs,
                "dual_event_service" to nowMs - 3 * dayMs,
                "dst_fallback_early" to Instant.parse("2026-11-01T04:30:00Z").toEpochMilli(),
                "dst_fallback_late" to Instant.parse("2026-11-02T04:30:00Z").toEpochMilli(),
            )
            val expectedViews = mapOf(
                "b_now" to 2L,
                "b_future_same_day" to 1L,
            )

            val repo = ChannelStatisticsRepository()
            val nyZone = ZoneId.of("America/New_York")
            capture.statements.clear()
            val nyStats = (repo.getStats("ch_main", "u2", nyZone, nowMs) as ChannelStatisticsResult.Ok).stats
            assertEquals(
                expectedDailyActivity(expectedPosts.values, nyZone, nowMs),
                nyStats.dailyActivity14d,
                "America/New_York fall-back DST mismatch ($modeSuffix)",
            )
            assertEquals(expectedPosts.size, nyStats.totalPosts)
            assertEquals(6, nyStats.postsLast7Days)
            assertEquals(2, nyStats.postsPrevious7Days)
            assertEquals(11, nyStats.postsLast30Days)
            assertEquals(200, nyStats.postTrendPercent)
            assertEquals(3L, nyStats.totalViews)
            assertEquals(2L, nyStats.maxViews)
            assertEquals(
                listOf(
                    ChannelStatsTopPostResponse("b_now", nowMs, 2L),
                    ChannelStatsTopPostResponse("b_future_same_day", nowMs + 1_000L, 1L),
                    ChannelStatsTopPostResponse("dst_fallback_late", Instant.parse("2026-11-02T04:30:00Z").toEpochMilli(), 0L),
                    ChannelStatsTopPostResponse("dst_fallback_early", Instant.parse("2026-11-01T04:30:00Z").toEpochMilli(), 0L),
                    ChannelStatsTopPostResponse("dual_v2_recent", nowMs - 2 * dayMs, 0L),
                ),
                nyStats.topPosts,
            )
            assertEquals(expectedViews.values.sum(), nyStats.totalViews)
            assertTrue(capture.statements.size <= 8, "partial-view query count=${capture.statements.size}")
            assertTrue(capture.statements.count { it.contains("LIMIT ?", ignoreCase = true) } >= 2)

            capture.statements.clear()
            val zeroViewStats = (repo.getStats("ch_empty", "u2", ZoneId.of("UTC"), nowMs) as ChannelStatisticsResult.Ok).stats
            assertEquals(6, zeroViewStats.totalPosts)
            assertEquals(0L, zeroViewStats.totalViews)
            assertEquals(0L, zeroViewStats.maxViews)
            assertEquals(0L, zeroViewStats.averageViewsPerPost)
            assertEquals(0.0, zeroViewStats.reachPercent)
            assertNull(zeroViewStats.postTrendPercent)
            assertEquals(
                listOf("zero_view_b", "zero_view_a", "zero_view_c", "zero_view_d", "zero_view_e"),
                zeroViewStats.topPosts.map { it.messageId },
            )
            val topPostStatement = capture.statements.last()
            assertTrue(topPostStatement.contains("LIMIT ?", ignoreCase = true))
            assertFalse(
                topPostStatement.contains("channel_message_views", ignoreCase = true),
                "zero-view Top 5 should skip channel_message_views: $topPostStatement",
            )

            val springNowMs = Instant.parse("2026-03-09T04:30:00Z").toEpochMilli()
            val springEarlyMs = Instant.parse("2026-03-08T06:30:00Z").toEpochMilli()
            val springAfterMs = Instant.parse("2026-03-08T07:30:00Z").toEpochMilli()
            transaction {
                insertV2Message("dst_spring_before", "ch_other", "u2", "DATA", "MESSAGE", springEarlyMs)
                insertV2Message("dst_spring_after", "ch_other", "u2", "DATA", "MESSAGE", springAfterMs)
            }
            val springStats = (repo.getStats("ch_other", "u2", nyZone, springNowMs) as ChannelStatisticsResult.Ok).stats
            assertEquals(
                expectedDailyActivity(listOf(nowMs, springEarlyMs, springAfterMs), nyZone, springNowMs),
                springStats.dailyActivity14d,
                "America/New_York spring-forward DST mismatch ($modeSuffix)",
            )
        }
    }

    @Test
    fun `repository aggregates large channel on DB side with bounded queries and row counts`() = runBlocking {
        val capture = SqlCapture()
        val nowMs = Instant.parse("2026-12-27T18:00:00Z").toEpochMilli()
        val shanghaiZone = ZoneId.of("Asia/Shanghai")
        Database.connect(
            "jdbc:h2:mem:channel-stats-scale-${counter.incrementAndGet()};DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver",
            databaseConfig = DatabaseConfig { sqlLogger = capture },
        )
        initDatabase()
        UserRepository().createDefaultUsers()
        seedChannelAndGroup(nowMs)

        val totalSubscribers = 2_500
        val expectedAdmins = 5
        val eligibleCount = 2_000
        val expectedTimestamps = ArrayList<Long>(eligibleCount)
        val expectedViewsByMessage = HashMap<String, Long>(eligibleCount)
        val expectedTopCandidates = ArrayList<ChannelStatsTopPostResponse>(eligibleCount)

        transaction {
            Chats.insert {
                it[id] = "ch_scale"
                it[isGroup] = true
                it[chatType] = ChatType.CHANNEL
                it[groupName] = "Scale Channel"
            }
            val extraUserIds = (5..totalSubscribers).map { index -> "scale_u$index" }
            Users.batchInsert(extraUserIds) { userId ->
                this[Users.id] = userId
                this[Users.name] = userId
                this[Users.email] = "$userId@test.local"
                this[Users.passwordHash] = "hash"
            }
            val participantRows = (1..totalSubscribers).map { index ->
                val userId = if (index <= 4) "u$index" else "scale_u$index"
                val role = when {
                    index == 1 -> "OWNER"
                    index <= expectedAdmins -> "ADMIN"
                    else -> "MEMBER"
                }
                userId to role
            }
            ChatParticipants.batchInsert(participantRows) { (userId, role) ->
                this[ChatParticipants.chatId] = "ch_scale"
                this[ChatParticipants.userId] = userId
                this[ChatParticipants.role] = role
                this[ChatParticipants.joinedAt] = nowMs
            }

            val v2Messages = ArrayList<Triple<String, String, Long>>(eligibleCount + 150)
            val serviceRows = ArrayList<Triple<String, String, Pair<Long, Long?>>>(500)
            for (index in 0 until eligibleCount) {
                val daysAgo = (index % 45).toLong()
                val minuteOffset = (index % 1_200).toLong() * 60_000L
                val timestamp = nowMs - daysAgo * dayMs - minuteOffset
                val messageId = when {
                    index % 5 == 0 -> "legacy_${index.toString().padStart(5, '0')}"
                    else -> "post_${index.toString().padStart(5, '0')}"
                }
                when {
                    index % 5 == 0 -> {
                        serviceRows += Triple(messageId, "TEXT", timestamp to null)
                    }
                    index % 5 == 1 -> {
                        v2Messages += Triple(messageId, "MESSAGE", timestamp)
                        serviceRows += Triple(messageId, "TEXT", (timestamp - 20 * dayMs) to null)
                    }
                    else -> {
                        v2Messages += Triple(messageId, "MESSAGE", timestamp)
                    }
                }
                expectedTimestamps += timestamp
            }

            for (index in 0 until 50) {
                v2Messages += Triple("evt_$index", "EVENT", nowMs - index * 60_000L)
                v2Messages += Triple("int_$index", "INTERNAL", nowMs - index * 60_000L)
                val deletedId = "deleted_$index"
                v2Messages += Triple(deletedId, "MESSAGE", nowMs - index * 60_000L)
                serviceRows += Triple(deletedId, "TEXT", (nowMs - 40 * dayMs) to (nowMs - 39 * dayMs))
                val systemId = "system_$index"
                v2Messages += Triple(systemId, "MESSAGE", nowMs - index * 60_000L)
                serviceRows += Triple(systemId, " SYSTEM ", (nowMs - index * 60_000L) to null)
            }

            MessagingV2Messages.batchInsert(v2Messages) { (messageId, recordClass, timestamp) ->
                this[MessagingV2Messages.id] = messageId
                this[MessagingV2Messages.conversationId] = "ch_scale"
                this[MessagingV2Messages.senderUserId] = "u1"
                this[MessagingV2Messages.senderDeviceId] = 1
                this[MessagingV2Messages.kind] = if (recordClass == "MESSAGE") "DATA" else "SK_DIST"
                this[MessagingV2Messages.recordClass] = recordClass
                this[MessagingV2Messages.clientTimestamp] = timestamp
                this[MessagingV2Messages.serverTimestamp] = timestamp
                this[MessagingV2Messages.requestDigest] = messageId.padEnd(64, 'b').take(64)
            }
            ServiceMessages.batchInsert(serviceRows) { (messageId, type, tsPair) ->
                this[ServiceMessages.id] = messageId
                this[ServiceMessages.chatId] = "ch_scale"
                this[ServiceMessages.senderId] = "u1"
                this[ServiceMessages.content] = "PLAIN_SCALE_CONTENT"
                this[ServiceMessages.type] = type
                this[ServiceMessages.timestamp] = tsPair.first
                this[ServiceMessages.deletedAt] = tsPair.second
            }
            MessagingV2Envelopes.insert {
                it[id] = "env_scale_secret"
                it[messageId] = "post_00001"
                it[recipientUserId] = "u2"
                it[recipientDeviceId] = 1
                it[ciphertextType] = "SENDER_KEY"
                it[ciphertext] = "SCALE_CIPHERTEXT_SECRET"
                it[serverTimestamp] = nowMs
            }
            StarMessages.insert {
                it[userId] = "u1"
                it[messageId] = "post_00001"
                it[starredAt] = nowMs
            }
            ServiceMessageReactions.insert {
                it[messageId] = "post_00001"
                it[botUserId] = "u1"
                it[emoji] = "👍"
                it[reactedAt] = nowMs
            }
            ChannelPostComments.insert {
                it[id] = "cmt_scale"
                it[channelId] = "ch_scale"
                it[postId] = "post_00001"
                it[authorId] = "u1"
                it[content] = "SCALE_COMMENT_SECRET"
                it[createdAt] = nowMs
            }

            val viewPairs = ArrayList<Pair<String, String>>(10_000)
            for (index in 0 until eligibleCount) {
                val messageId = if (index % 5 == 0) {
                    "legacy_${index.toString().padStart(5, '0')}"
                } else {
                    "post_${index.toString().padStart(5, '0')}"
                }
                val viewCount = when (index) {
                    1 -> 80
                    2 -> 75
                    3 -> 70
                    4 -> 65
                    5 -> 60
                    else -> if (index < 1_000) ((index % 9) + 1) else 0
                }
                if (viewCount > 0) {
                    expectedViewsByMessage[messageId] = viewCount.toLong()
                    for (viewerIndex in 1..viewCount) {
                        val viewerId = if (viewerIndex <= 4) "u$viewerIndex" else "scale_u$viewerIndex"
                        viewPairs += messageId to viewerId
                    }
                }
                expectedTopCandidates += ChannelStatsTopPostResponse(
                    messageId = messageId,
                    timestamp = expectedTimestamps[index],
                    viewCount = viewCount.toLong(),
                )
            }
            for (index in 0 until 50) {
                viewPairs += "deleted_$index" to "u1"
                viewPairs += "system_$index" to "u1"
                viewPairs += "orphan_$index" to "u1"
            }
            ChannelMessageViews.batchInsert(viewPairs) { (messageId, viewerId) ->
                this[ChannelMessageViews.chatId] = "ch_scale"
                this[ChannelMessageViews.messageId] = messageId
                this[ChannelMessageViews.viewerId] = viewerId
                this[ChannelMessageViews.viewedAt] = nowMs
            }
        }

        val start7d = nowMs - 7 * dayMs
        val start14d = nowMs - 14 * dayMs
        val start30d = nowMs - 30 * dayMs
        val expectedLast7d = expectedTimestamps.count { it in start7d..nowMs }
        val expectedPrev7d = expectedTimestamps.count { it >= start14d && it < start7d }
        val expectedLast30d = expectedTimestamps.count { it in start30d..nowMs }
        val expectedTrend = (((expectedLast7d - expectedPrev7d).toDouble() / expectedPrev7d.toDouble()) * 100.0).roundToInt()
        val expectedTotalViews = expectedViewsByMessage.values.sum()
        val expectedMaxViews = expectedViewsByMessage.values.maxOrNull()
        val expectedAvgViews = (expectedTotalViews.toDouble() / eligibleCount.toDouble()).roundToLong()
        val expectedReach = (expectedAvgViews.toDouble() / totalSubscribers.toDouble()) * 100.0
        val expectedTopPosts = expectedTopCandidates
            .sortedWith(
                compareByDescending<ChannelStatsTopPostResponse> { it.viewCount }
                    .thenByDescending { it.timestamp }
                    .thenByDescending { it.messageId },
            )
            .take(5)

        val repo = ChannelStatisticsRepository()
        capture.statements.clear()
        val stats = (repo.getStats("ch_scale", "u1", shanghaiZone, nowMs) as ChannelStatisticsResult.Ok).stats

        assertEquals(totalSubscribers, stats.subscriberCount)
        assertEquals(expectedAdmins, stats.adminCount)
        assertFalse(stats.discussionBound)
        assertEquals(eligibleCount, stats.totalPosts)
        assertEquals(expectedLast7d, stats.postsLast7Days)
        assertEquals(expectedPrev7d, stats.postsPrevious7Days)
        assertEquals(expectedLast30d, stats.postsLast30Days)
        assertEquals(expectedTrend, stats.postTrendPercent)
        assertEquals(expectedLast7d.toDouble() / 7.0, stats.averagePostsPerDay7d)
        assertEquals(expectedDailyActivity(expectedTimestamps, shanghaiZone, nowMs), stats.dailyActivity14d)
        assertEquals(expectedTotalViews, stats.totalViews)
        assertEquals(eligibleCount, stats.viewCountPosts)
        assertEquals(expectedAvgViews, stats.averageViewsPerPost)
        assertEquals(expectedMaxViews, stats.maxViews)
        assertEquals(expectedReach, stats.reachPercent)
        assertEquals(expectedTopPosts, stats.topPosts)

        assertEquals(7, capture.statements.size, "unexpected SQL count: ${capture.statements}")
        assertTrue(capture.statements.none { it.contains("messaging_v2_envelopes", ignoreCase = true) })
        assertTrue(capture.statements.none { it.contains("content", ignoreCase = true) })
        assertTrue(capture.statements.none { it.contains("star_messages", ignoreCase = true) })
        assertTrue(capture.statements.none { it.contains("service_message_reactions", ignoreCase = true) })
        assertTrue(capture.statements.none { it.contains("channel_post_comments", ignoreCase = true) })
        assertTrue(capture.statements.any { it.contains("FROM chat_participants", ignoreCase = true) && it.contains("COUNT(", ignoreCase = true) && it.contains("SUM(", ignoreCase = true) })
        assertTrue(capture.statements.any { it.contains("total_posts", ignoreCase = true) && it.contains("COUNT(", ignoreCase = true) && it.contains("SUM(", ignoreCase = true) })
        assertTrue(capture.statements.any { it.contains("total_views", ignoreCase = true) && it.contains("SUM(", ignoreCase = true) && it.contains("MAX(", ignoreCase = true) })
        assertTrue(capture.statements.last().contains("LIMIT ?", ignoreCase = true))

        capture.statements.clear()
        val emptyStats = (repo.getStats("ch_empty", "u2", shanghaiZone, nowMs) as ChannelStatisticsResult.Ok).stats
        assertEquals(0, emptyStats.totalPosts)
        assertEquals(5, capture.statements.size, "empty channel should short-circuit before view/top queries: ${capture.statements}")
        assertTrue(capture.statements.none { it.contains("channel_message_views", ignoreCase = true) })
    }

    private fun expectedDailyActivity(
        timestamps: Collection<Long>,
        zoneId: ZoneId,
        nowEpochMs: Long,
    ): List<ChannelStatsDailyPointResponse> {
        val today = Instant.ofEpochMilli(nowEpochMs).atZone(zoneId).toLocalDate()
        val windowStartDate = today.minusDays(13L)
        val dailyCounts = HashMap<LocalDate, Int>()
        timestamps.forEach { timestamp ->
            val postDate = Instant.ofEpochMilli(timestamp).atZone(zoneId).toLocalDate()
            if (!postDate.isBefore(windowStartDate) && !postDate.isAfter(today)) {
                dailyCounts[postDate] = (dailyCounts[postDate] ?: 0) + 1
            }
        }
        return (0 until 14).map { offset ->
            val date = windowStartDate.plusDays(offset.toLong())
            ChannelStatsDailyPointResponse(
                date = date.toString(),
                label = date.format(dayLabelFormatter),
                postCount = dailyCounts[date] ?: 0,
            )
        }
    }

    private companion object {
        val counter = AtomicInteger()
    }
}

private object ChannelStatsTestAiGateway : AiGateway {
    override val model: String = "test-model"
}
