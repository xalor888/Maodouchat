package com.maodouchat.server

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.EncryptedAttachments
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.Posts
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.messaging.v2.MessagingV2RecordClass
import com.maodouchat.server.plugins.configureAdminEnhanceRouting
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureDeveloperRouting
import com.maodouchat.server.plugins.configurePollRouting
import com.maodouchat.server.plugins.configureRouting
import com.maodouchat.server.plugins.configureSecretSurfaceRouting
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureSockets
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.AnnouncementRepository
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.RateLimitStatsRepository
import com.maodouchat.server.repository.SignalingRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.UserTagRepository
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
import java.sql.DriverManager
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.Tag
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * P0-18：管理后台排行在**真 PostgreSQL** 上的回归证据。
 *
 * 根因是 `messaging_v2_messages.sender_user_id` 为兼容 `system` 发件人已没有指向
 * `users.id` 的外键，而排行查询用 Exposed 无参 `innerJoin` 依赖该外键推导连接条件。
 * H2 建表会带上代码里的列级外键，无法复现「旧库已删外键」的行为，所以这里必须跑 PG。
 */
@Tag("postgres")
class PostgresAdminRankingRouteTest {

    private val json = Json { ignoreUnknownKeys = true }
    private val groupChatId = "rank_group_g1"

    private fun postgresBaseUrl(): String {
        val baseUrl = System.getenv("POSTGRES_TEST_DATABASE_URL")
            ?.takeIf(String::isNotBlank)
            ?: error("POSTGRES_TEST_DATABASE_URL is required for postgresIntegrationTest")
        require(baseUrl.startsWith("jdbc:postgresql://")) { "PostgreSQL integration URL required" }
        return baseUrl
    }

    /** 每个用例独立 schema，避免同库其它 PG 用例留下的表/行串台。 */
    private fun newScopedDatabaseUrl(): String {
        val baseUrl = postgresBaseUrl()
        val schema = "maodou_rank_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        DriverManager.getConnection(baseUrl).use { connection ->
            connection.createStatement().use { it.execute("CREATE SCHEMA \"$schema\"") }
        }
        return baseUrl + (if ('?' in baseUrl) "&" else "?") + "currentSchema=$schema"
    }

    private fun connect(url: String): Database =
        Database.connect(url, driver = "org.postgresql.Driver")

    /** 2 个用户 + 5 条用户消息 + 1 条 system 消息；动态/附件各给两条用户数据。 */
    private fun seedRankingData() = transaction {
        Chats.insert {
            it[id] = groupChatId
            it[isGroup] = true
            it[chatType] = "GROUP"
            it[groupName] = "Ranking Group"
            it[memberRevision] = 5L
        }

        fun message(id: String, senderUserId: String, recordClass: String, timestamp: Long) {
            MessagingV2Messages.insert {
                it[MessagingV2Messages.id] = id
                it[conversationId] = groupChatId
                it[MessagingV2Messages.senderUserId] = senderUserId
                it[senderDeviceId] = 1
                it[kind] = "DATA"
                it[MessagingV2Messages.recordClass] = recordClass
                it[groupRevision] = 5L
                it[clientTimestamp] = timestamp
                it[serverTimestamp] = timestamp
                it[requestDigest] = "digest-$id"
            }
        }

        message("rank_m1", "u1", MessagingV2RecordClass.MESSAGE, 1_001L)
        message("rank_m2", "u1", MessagingV2RecordClass.MESSAGE, 1_002L)
        message("rank_m3", "u1", MessagingV2RecordClass.MESSAGE, 1_003L)
        // 非 MESSAGE 记录与用户消息一样带 senderUserId，但不得进入消息数排行。
        message("rank_m4_event", "u1", MessagingV2RecordClass.EVENT, 1_004L)
        message("rank_m5", "u2", MessagingV2RecordClass.MESSAGE, 1_005L)
        message("rank_m6", "u2", MessagingV2RecordClass.MESSAGE, 1_006L)
        message("rank_m7_system", "system", MessagingV2RecordClass.MESSAGE, 1_007L)

        Posts.insert {
            it[id] = "rank_post_1"
            it[authorId] = "u1"
            it[content] = "one"
            it[createdAt] = 2_001L
            it[status] = "PUBLISHED"
        }
        listOf("rank_post_2" to 2_002L, "rank_post_3" to 2_003L).forEach { (id, createdAt) ->
            Posts.insert {
                it[Posts.id] = id
                it[authorId] = "u2"
                it[content] = id
                it[Posts.createdAt] = createdAt
                it[status] = "PUBLISHED"
            }
        }

        EncryptedAttachments.insert {
            it[id] = "rank_att_1"
            it[chatId] = groupChatId
            it[uploaderId] = "u1"
            it[cipherSha256] = "a".repeat(64)
            it[cipherSize] = 100L
            it[status] = "COMMITTED"
            it[createdAt] = 3_001L
        }
        EncryptedAttachments.insert {
            it[id] = "rank_att_2"
            it[chatId] = groupChatId
            it[uploaderId] = "u2"
            it[cipherSha256] = "b".repeat(64)
            it[cipherSize] = 300L
            it[status] = "COMMITTED"
            it[createdAt] = 3_002L
        }
    }

    private fun Application.moduleUnderTest() {
        connect(ServerConfig.databaseUrl)
        initDatabase()
        val userRepo = UserRepository()
        userRepo.createDefaultUsers()
        seedRankingData()
        configureAuthentication()
        configureSerialization()
        configureStatusPages()
        val signalingRepo = SignalingRepository()
        val callInviteRateLimiter = CallInviteRateLimiter()
        configureSockets(userRepo, signalingRepo = signalingRepo, callInviteRateLimiter = callInviteRateLimiter)
        configureRouting(
            userRepo,
            PostRepository(),
            RankingFakeAiGateway(),
            signalingRepo = signalingRepo,
            callInviteRateLimiter = callInviteRateLimiter
        )
        configurePollRouting()
        configureDeveloperRouting()
        configureAdminEnhanceRouting(
            announcementRepo = AnnouncementRepository(),
            userTagRepo = UserTagRepository(),
            rateLimitStatsRepo = RateLimitStatsRepository()
        )
        configureSecretSurfaceRouting(userRepo = userRepo)
    }

    private class RankingFakeAiGateway : AiGateway {
        override val model: String = "ranking-model"
    }

    private fun extractToken(body: String): String =
        (json.parseToJsonElement(body) as JsonObject)["token"]!!.jsonPrimitive.content

    private suspend fun io.ktor.client.HttpClient.warmUp() {
        val response = get("/health/live")
        assertTrue("预热请求应当成功，实际 ${response.status}") { response.status.value in 200..499 }
    }

    private suspend fun io.ktor.client.HttpClient.adminToken(): String {
        val login = post("/api/auth/login") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"alex@example.com","password":"password123"}""")
        }
        assertEquals(HttpStatusCode.OK, login.status, login.bodyAsText())
        val adminSession = post("/api/admin/session") {
            header(HttpHeaders.Authorization, "Bearer ${extractToken(login.bodyAsText())}")
            contentType(ContentType.Application.Json)
            setBody("""{"password":"password123"}""")
        }
        assertEquals(HttpStatusCode.OK, adminSession.status, adminSession.bodyAsText())
        return extractToken(adminSession.bodyAsText())
    }

    private fun JsonObject.rankingEntries(field: String): List<JsonObject> =
        this[field]!!.jsonArray.map { it.jsonObject }

    @Test
    fun `GET admin ranking returns 200 with correct counts and excludes the system sender`() = testApplication {
        System.setProperty("DATABASE_URL", newScopedDatabaseUrl())
        System.setProperty("DATABASE_DRIVER", "org.postgresql.Driver")
        System.setProperty("JWT_SECRET", "test-secret-12345678901234567890")
        System.setProperty("AUTH_RATE_LIMIT_PER_MINUTE", "1000")
        System.setProperty("MASTER_ADMINS", "u1")
        System.setProperty("SEED_DEMO_USERS", "false")
        application { moduleUnderTest() }
        client.warmUp()

        val response = client.get("/api/admin/ranking") {
            header(HttpHeaders.Authorization, "Bearer ${client.adminToken()}")
        }
        val body = response.bodyAsText()
        assertEquals(HttpStatusCode.OK, response.status, body)

        val root = json.parseToJsonElement(body).jsonObject
        listOf("topMessagers", "topPosters", "topStorageUsers", "mostActiveGroups").forEach { field ->
            assertTrue("$field 必须是 JSON 数组：$body") { root[field] is kotlinx.serialization.json.JsonArray }
        }

        val messagers = root.rankingEntries("topMessagers")
        assertEquals(listOf("u1", "u2"), messagers.map { it["userId"]!!.jsonPrimitive.content })
        assertEquals(listOf(3L, 2L), messagers.map { it["value"]!!.jsonPrimitive.long })
        assertEquals(listOf("陈亚历克斯", "Alice Chen"), messagers.map { it["userName"]!!.jsonPrimitive.content })
        assertFalse(messagers.any { it["userId"]!!.jsonPrimitive.content == "system" }, body)

        val posters = root.rankingEntries("topPosters")
        assertEquals(listOf("u2", "u1"), posters.map { it["userId"]!!.jsonPrimitive.content })
        assertEquals(listOf(2L, 1L), posters.map { it["value"]!!.jsonPrimitive.long })

        val storageUsers = root.rankingEntries("topStorageUsers")
        assertEquals(listOf("u2", "u1"), storageUsers.map { it["userId"]!!.jsonPrimitive.content })
        assertEquals(listOf(300L, 100L), storageUsers.map { it["value"]!!.jsonPrimitive.long })
        assertTrue(storageUsers.all { it["detail"]!!.jsonPrimitive.content == "bytes" }, body)

        val groups = root.rankingEntries("mostActiveGroups")
        assertEquals(1, groups.size, body)
        assertEquals(groupChatId, groups.single()["userId"]!!.jsonPrimitive.content)
        assertEquals("Ranking Group", groups.single()["userName"]!!.jsonPrimitive.content)
        assertEquals(6L, groups.single()["value"]!!.jsonPrimitive.long)
    }

    @Test
    fun `sender user id column keeps production width index and no users foreign key`() {
        val url = newScopedDatabaseUrl()
        System.setProperty("DATABASE_URL", url)
        System.setProperty("DATABASE_DRIVER", "org.postgresql.Driver")
        val database = connect(url)
        initDatabase()

        transaction(database) {
            val column = exec<Triple<String, Int, String>>(
                """
                SELECT data_type, character_maximum_length, is_nullable
                FROM information_schema.columns
                WHERE table_schema = CURRENT_SCHEMA
                  AND table_name = 'messaging_v2_messages'
                  AND column_name = 'sender_user_id'
                """.trimIndent()
            ) { rs ->
                check(rs.next()) { "messaging_v2_messages.sender_user_id is missing" }
                Triple(rs.getString(1), rs.getInt(2), rs.getString(3))
            }
            requireNotNull(column) { "messaging_v2_messages.sender_user_id is missing" }
            assertEquals("character varying", column.first)
            assertEquals(50, column.second)
            assertEquals("NO", column.third)

            val foreignKeys = exec<List<String>>(
                """
                SELECT tc.constraint_name
                FROM information_schema.table_constraints tc
                JOIN information_schema.key_column_usage kcu
                  ON tc.constraint_name = kcu.constraint_name
                 AND tc.constraint_schema = kcu.constraint_schema
                WHERE LOWER(tc.table_name) = 'messaging_v2_messages'
                  AND LOWER(kcu.column_name) = 'sender_user_id'
                  AND tc.constraint_type = 'FOREIGN KEY'
                  AND tc.table_schema = CURRENT_SCHEMA
                  AND kcu.table_schema = CURRENT_SCHEMA
                """.trimIndent()
            ) { rs ->
                buildList {
                    while (rs.next()) add(rs.getString(1))
                }
            }.orEmpty()
            assertTrue(foreignKeys.isEmpty(), "旧库已删除 sender_user_id 外键，实际仍有：$foreignKeys")

            val indexDefinition = exec<String>(
                """
                SELECT indexdef
                FROM pg_indexes
                WHERE schemaname = CURRENT_SCHEMA
                  AND tablename = 'messaging_v2_messages'
                  AND indexname = 'idx_messaging_v2_messages_sender_time'
                """.trimIndent()
            ) { rs ->
                check(rs.next()) { "idx_messaging_v2_messages_sender_time is missing" }
                rs.getString(1)
            }
            requireNotNull(indexDefinition) { "idx_messaging_v2_messages_sender_time is missing" }
            assertTrue(
                indexDefinition.contains("(sender_user_id, server_timestamp)"),
                "索引列与历史库不一致：$indexDefinition"
            )
        }
    }
}
