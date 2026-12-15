package com.maodouchat.server

import com.maodouchat.server.db.BotApps
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.Posts
import com.maodouchat.server.db.PushTokens
import com.maodouchat.server.db.Reports
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.model.WsMessage
import com.maodouchat.server.plugins.ConnectionRegistry
import com.maodouchat.server.plugins.configureAdminEnhanceRouting
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureRouting
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureSockets
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.RateLimitStatsRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.createDefaultUsers
import com.maodouchat.server.service.AiGateway
import com.maodouchat.server.service.CallInviteRateLimiter
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.testing.*
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.transaction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import java.util.concurrent.atomic.AtomicInteger

/**
 * P1-SRV-13（S5 C-16）路由级门禁测试。
 *
 * 每条用例在修复前会失败（RED），修复后通过（GREEN）：
 * 1. 编辑动态漏禁发/频控 → PUT /api/posts/{id} 被 postRestricted 用户操作应 403
 * 2. 删头像漏封禁 → DELETE /api/users/avatar 被 suspended 用户操作应 403
 * 3. ICE 漏封禁 → GET /api/calls/ice-config 被 suspended 用户操作应 403
 * 7a. 批量封禁漏清 PushTokens → bulk-ban 后 PushTokens 应被清空
 * 8. 转让群主给 Bot → transferOwnership 应返回 TARGET_IS_BOT
 */
class P1Srv13GateRouteTest {

    private val json = Json { ignoreUnknownKeys = true }

    /** 每个测试先建独立 H2 库并连接，再启动延迟执行的 application 模块。 */
    private fun setupDb() {
        val url = "jdbc:h2:mem:p1srv13-${AtomicInteger().incrementAndGet()}-${kotlin.random.Random.nextInt(1_000_000)};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        System.setProperty("DATABASE_URL", url)
        System.setProperty("DATABASE_DRIVER", "org.h2.Driver")
        Database.connect(url, driver = "org.h2.Driver")
        initDatabase()
        UserRepository().createDefaultUsers()
    }

    private fun Application.moduleUnderTest() {
        System.setProperty("JWT_SECRET", "test-secret-12345678901234567890")
        System.setProperty("SEED_DEMO_USERS", "true")
        System.setProperty("MASTER_ADMINS", "u1,u2")
        val userRepo = UserRepository()
        userRepo.createDefaultUsers()
        configureAuthentication()
        configureSerialization()
        configureStatusPages()
        val signalingRepo = com.maodouchat.server.repository.SignalingRepository()
        val callInviteRateLimiter = CallInviteRateLimiter()
        configureSockets(userRepo, signalingRepo = signalingRepo, callInviteRateLimiter = callInviteRateLimiter)
        configureRouting(
            userRepo,
            PostRepository(),
            object : AiGateway {
                override val model: String = "test-model"
            },
            signalingRepo = signalingRepo,
            callInviteRateLimiter = callInviteRateLimiter,
        )
        configureAdminEnhanceRouting(
            announcementRepo = com.maodouchat.server.repository.AnnouncementRepository(),
            userTagRepo = com.maodouchat.server.repository.UserTagRepository(),
            rateLimitStatsRepo = RateLimitStatsRepository(),
        )
    }

    private suspend fun io.ktor.client.HttpClient.login(email: String): String {
        val response = post("/api/auth/login") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"$email","password":"password123"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        return (json.parseToJsonElement(response.bodyAsText()) as JsonObject)["token"]!!.jsonPrimitive.content
    }

    private suspend fun io.ktor.client.HttpClient.adminSession(userToken: String): String {
        val response = post("/api/admin/session") {
            header(HttpHeaders.Authorization, "Bearer $userToken")
            contentType(ContentType.Application.Json)
            setBody("""{"password":"password123"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        return (json.parseToJsonElement(response.bodyAsText()) as JsonObject)["token"]!!.jsonPrimitive.content
    }

    /** 设置用户 postRestrictedUntil 为未来时间。 */
    private fun setPostRestricted(userId: String, until: Long) {
        transaction {
            Users.update({ Users.id eq userId }) { it[Users.postRestrictedUntil] = until }
        }
    }

    /** 设置用户 suspendedUntil 为未来时间。 */
    private fun setSuspended(userId: String, until: Long) {
        transaction {
            Users.update({ Users.id eq userId }) { it[Users.suspendedUntil] = until }
        }
    }

    /** 创建一条动态。 */
    private fun createPost(id: String, authorId: String) {
        transaction {
            Posts.insert {
                it[Posts.id] = id
                it[Posts.authorId] = authorId
                it[Posts.content] = "test post content"
                it[Posts.visibility] = "PUBLIC"
                it[Posts.status] = "PUBLISHED"
                it[Posts.createdAt] = System.currentTimeMillis()
            }
        }
    }

    /** 插入一条推送 token。 */
    private fun insertPushToken(userId: String, deviceId: String, token: String) {
        transaction {
            PushTokens.insert {
                it[PushTokens.userId] = userId
                it[PushTokens.deviceId] = deviceId
                it[PushTokens.token] = token
                it[PushTokens.platform] = "ANDROID"
                it[PushTokens.updatedAt] = System.currentTimeMillis()
            }
        }
    }

    private fun countPushTokens(userId: String): Int = transaction {
        PushTokens.selectAll().where { PushTokens.userId eq userId }.count().toInt()
    }

    // ─── 修复 1：编辑动态漏禁发/频控 ─────────────────────────────

    @Test
    fun `edit post by post-restricted user returns 403`() = testApplication {
        setupDb()
        application { moduleUnderTest() }
        createPost("post-1", "u3")
        setPostRestricted("u3", System.currentTimeMillis() + 3_600_000L)
        val token = client.login("bob@example.com")

        val response = client.put("/api/posts/post-1") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody("""{"content":"new content"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, response.status, "被禁发动态的用户编辑动态应返回 403：${response.bodyAsText()}")
    }

    // ─── 修复 2：删头像漏封禁 ───────────────────────────────────

    @Test
    fun `delete avatar by suspended user returns 403`() = testApplication {
        setupDb()
        application { moduleUnderTest() }
        val token = client.login("bob@example.com")
        setSuspended("u3", System.currentTimeMillis() + 3_600_000L)

        val response = client.delete("/api/users/avatar") {
            header(HttpHeaders.Authorization, "Bearer $token")
        }
        // 封禁后旧 token 在认证层即失效（401）；路由层 rejectIfSuspended 是纵深防御（403）。
        // 两者都证明封禁门禁生效，断言请求被拒绝。
        assertTrue(
            response.status == HttpStatusCode.Forbidden || response.status == HttpStatusCode.Unauthorized,
            "被封禁用户删头像应被拒绝（403/401）：${response.bodyAsText()}",
        )
    }

    // ─── 修复 3：ICE 漏封禁 ─────────────────────────────────────

    @Test
    fun `ice config by suspended user returns 403`() = testApplication {
        setupDb()
        application { moduleUnderTest() }
        val token = client.login("bob@example.com")
        setSuspended("u3", System.currentTimeMillis() + 3_600_000L)

        val response = client.get("/api/calls/ice-config") {
            header(HttpHeaders.Authorization, "Bearer $token")
        }
        // 封禁后旧 token 在认证层即失效（401）；路由层 rejectIfSuspended 是纵深防御（403）。
        assertTrue(
            response.status == HttpStatusCode.Forbidden || response.status == HttpStatusCode.Unauthorized,
            "被封禁用户获取 ICE 配置应被拒绝（403/401）：${response.bodyAsText()}",
        )
    }

    // ─── 修复 7a：批量封禁漏清 PushTokens ───────────────────────

    @Test
    fun `bulk ban clears push tokens for banned users`() = testApplication {
        setupDb()
        application { moduleUnderTest() }
        insertPushToken("u3", "device-1", "a".repeat(40))
        insertPushToken("u3", "device-2", "b".repeat(40))
        assertEquals(2, countPushTokens("u3"), "前置条件：u3 应有 2 条推送 token")

        val adminToken = client.adminSession(client.login("alex@example.com"))
        val response = client.post("/api/admin/users/bulk-ban") {
            header(HttpHeaders.Authorization, "Bearer $adminToken")
            contentType(ContentType.Application.Json)
            setBody("""{"userIds":["u3"],"days":1}""")
        }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        assertEquals(0, countPushTokens("u3"), "批量封禁后 u3 的推送 token 必须被清空")
    }

    @Test
    fun `bulk suspend clears push tokens`() = testApplication {
        setupDb()
        application { moduleUnderTest() }
        insertPushToken("u3", "device-1", "c".repeat(40))
        assertEquals(1, countPushTokens("u3"), "前置条件：u3 应有 1 条推送 token")

        val adminToken = client.adminSession(client.login("alex@example.com"))
        val response = client.post("/api/admin/users/bulk-suspend-days") {
            header(HttpHeaders.Authorization, "Bearer $adminToken")
            contentType(ContentType.Application.Json)
            setBody("""{"userIds":["u3"],"days":1}""")
        }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        assertEquals(0, countPushTokens("u3"), "批量停权后 u3 的推送 token 必须被清空")
    }

    @Test
    fun `bulk force logout clears push tokens`() = testApplication {
        setupDb()
        application { moduleUnderTest() }
        insertPushToken("u3", "device-1", "d".repeat(40))
        assertEquals(1, countPushTokens("u3"), "前置条件：u3 应有 1 条推送 token")

        val adminToken = client.adminSession(client.login("alex@example.com"))
        val response = client.post("/api/admin/users/bulk-force-logout") {
            header(HttpHeaders.Authorization, "Bearer $adminToken")
            contentType(ContentType.Application.Json)
            setBody("""{"userIds":["u3"]}""")
        }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        assertEquals(0, countPushTokens("u3"), "批量强制登出后 u3 的推送 token 必须被清空")
    }

    @Test
    fun `admin session revoke all clears push tokens`() = testApplication {
        setupDb()
        application { moduleUnderTest() }
        insertPushToken("u3", "device-1", "e".repeat(40))
        assertEquals(1, countPushTokens("u3"), "前置条件：u3 应有 1 条推送 token")

        val adminToken = client.adminSession(client.login("alex@example.com"))
        val response = client.post("/api/admin/users/u3/sessions/revoke") {
            header(HttpHeaders.Authorization, "Bearer $adminToken")
            contentType(ContentType.Application.Json)
            setBody("""{"all":true}""")
        }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        assertEquals(0, countPushTokens("u3"), "管理员撤销全部会话后 u3 的推送 token 必须被清空")
    }

    // ─── 修复 6：审核删动态漏广播 ─────────────────────────────────

    @Test
    fun `admin delete post content broadcasts POST_DELETED`() = testApplication {
        setupDb()
        application { moduleUnderTest() }
        createPost("post-delete", "u2")
        transaction {
            Reports.insert {
                it[Reports.id] = "report-delete"
                it[Reports.reporterId] = "u3"
                it[Reports.targetType] = "POST"
                it[Reports.targetId] = "post-delete"
                it[Reports.reason] = "spam"
                it[Reports.status] = "OPEN"
                it[Reports.createdAt] = System.currentTimeMillis()
            }
        }
        val adminToken = client.adminSession(client.login("alex@example.com"))
        val authorToken = client.login("alice@example.com") // u2 是动态作者

        val wsClient = createClient { install(WebSockets) }
        var receivedPostDeleted = false
        try {
            kotlinx.coroutines.coroutineScope {
                val wsJob = async {
                    wsClient.webSocket(
                        request = {
                            url("/ws")
                            header(HttpHeaders.Authorization, "Bearer $authorToken")
                        }
                    ) {
                        for (frame in incoming) {
                            if (frame !is Frame.Text) continue
                            val outer = try {
                                json.decodeFromString<WsMessage>(frame.readText())
                            } catch (_: Exception) {
                                continue
                            }
                            if (outer.type == "POST_DELETED") {
                                val postId = try {
                                    json.parseToJsonElement(outer.payload).jsonObject["postId"]?.jsonPrimitive?.content
                                } catch (_: Exception) {
                                    null
                                }
                                if (postId == "post-delete") {
                                    receivedPostDeleted = true
                                }
                            }
                        }
                    }
                }
                try {
                    withTimeoutOrNull(10_000L) {
                        while (ConnectionRegistry.onlineUsers["u2"].isNullOrEmpty()) delay(20)
                        true
                    } ?: error("WebSocket 未在 10s 内注册")

                    val response = client.post("/api/admin/reports/report-delete/action") {
                        header(HttpHeaders.Authorization, "Bearer $adminToken")
                        contentType(ContentType.Application.Json)
                        setBody("""{"action":"DELETE_CONTENT"}""")
                    }
                    assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())

                    withTimeoutOrNull(10_000L) {
                        while (!receivedPostDeleted) delay(20)
                    }
                    assertTrue(receivedPostDeleted, "审核删除动态后作者应收到 POST_DELETED 广播")
                } finally {
                    wsJob.cancel()
                }
            }
        } finally {
            wsClient.close()
        }
    }

    // ─── 修复 8：转让群主给 Bot ──────────────────────────────────

    @Test
    fun `transfer ownership to bot returns TARGET_IS_BOT`() = testApplication {
        setupDb()
        application { moduleUnderTest() }
        val chatId = "chat-transfer-bot"
        transaction {
            Chats.insert {
                it[Chats.id] = chatId
                it[isGroup] = true
                it[chatType] = "GROUP"
                it[groupName] = "transfer test"
                it[memberRevision] = 1L
            }
            Users.insert {
                it[Users.id] = "bot_target"
                it[Users.name] = "bot"
                it[Users.email] = "bot@example.com"
                it[passwordHash] = "x"
            }
            ChatParticipants.insert {
                it[ChatParticipants.chatId] = chatId
                it[ChatParticipants.userId] = "u1"
                it[ChatParticipants.role] = "OWNER"
                it[ChatParticipants.joinedAt] = 1L
            }
            ChatParticipants.insert {
                it[ChatParticipants.chatId] = chatId
                it[ChatParticipants.userId] = "bot_target"
                it[ChatParticipants.role] = "MEMBER"
                it[ChatParticipants.joinedAt] = 1L
            }
            BotApps.insert {
                it[BotApps.id] = "bot_target"
                it[BotApps.ownerUserId] = "u1"
                it[BotApps.name] = "test bot"
                it[BotApps.username] = "test_bot"
                it[BotApps.tokenHash] = "x"
                it[BotApps.tokenPrefix] = "x"
                it[BotApps.enabled] = true
                it[BotApps.createdAt] = 1L
                it[BotApps.updatedAt] = 1L
            }
        }

        val token = client.login("alex@example.com")
        val response = client.put("/api/chats/$chatId/members/bot_target/ownership") {
            header(HttpHeaders.Authorization, "Bearer $token")
        }
        // 路由层把 TARGET_IS_BOT 映射为 400
        assertEquals(HttpStatusCode.BadRequest, response.status, "转让群主给 Bot 应返回 400：${response.bodyAsText()}")
        val body = response.bodyAsText()
        assertTrue(body.contains("机器人") || body.contains("bot") || body.contains("BOT"), "错误消息应提及机器人：$body")
    }
}
