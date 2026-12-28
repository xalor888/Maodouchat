package com.maodouchat.server

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.plugins.configureAdminEnhanceRouting
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureDeveloperRouting
import com.maodouchat.server.plugins.configureMessagingV2Routing
import com.maodouchat.server.plugins.configurePollRouting
import com.maodouchat.server.plugins.configureRouting
import com.maodouchat.server.plugins.configureSecretSurfaceRouting
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.AnnouncementRepository
import com.maodouchat.server.repository.ConversationCreationRepository
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.RateLimitStatsRepository
import com.maodouchat.server.repository.SignalingRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.UserTagRepository
import com.maodouchat.server.repository.create
import com.maodouchat.server.repository.createDefaultUsers
import com.maodouchat.server.service.CallInviteRateLimiter
import com.maodouchat.server.messaging.v2.MessagingV2Repository
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.application.Application
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals

/**
 * 会话/群组授权矩阵共用装配：真实路由 + H2 内存库 + 种子账号（u1..u6）。
 *
 * 角色映射：u1 群主、u2 普通成员、u3 非成员、u4 管理员、u5 被群主拉黑者、u6 被封禁账号。
 */
abstract class ServerAuthzMatrixSupport {

    protected val json = Json { ignoreUnknownKeys = true }

    protected fun Application.moduleUnderTest() {
        System.setProperty(
            "DATABASE_URL",
            "jdbc:h2:mem:server-authz-${kotlin.random.Random.nextInt(1_000_000)}-${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1"
        )
        System.setProperty("DATABASE_DRIVER", "org.h2.Driver")
        System.setProperty("JWT_SECRET", "test-secret-12345678901234567890")
        System.setProperty("SEED_DEMO_USERS", "true")
        System.setProperty("AUTH_RATE_LIMIT_PER_MINUTE", "1000")
        Database.connect(ServerConfig.databaseUrl, driver = ServerConfig.databaseDriver)
        initDatabase()
        val userRepo = UserRepository()
        userRepo.createDefaultUsers()
        configureAuthentication()
        configureSerialization()
        configureStatusPages()
        val signalingRepo = SignalingRepository()
        val callInviteRateLimiter = CallInviteRateLimiter()
        configureRouting(
            userRepo,
            PostRepository(),
            FakeAiGateway(),
            signalingRepo = signalingRepo,
            callInviteRateLimiter = callInviteRateLimiter,
        )
        configurePollRouting()
        configureDeveloperRouting()
        configureAdminEnhanceRouting(
            announcementRepo = AnnouncementRepository(),
            userTagRepo = UserTagRepository(),
            rateLimitStatsRepo = RateLimitStatsRepository(),
        )
        configureSecretSurfaceRouting(userRepo = userRepo)
        configureMessagingV2Routing(MessagingV2Repository())
    }

    protected suspend fun HttpClient.login(email: String): String {
        val response = post("/api/auth/login") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"$email","password":"password123"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status, "登录失败: ${response.bodyAsText()}")
        return bodyJson(response.bodyAsText()).string("token")
            ?: error("登录响应缺少 token: ${response.bodyAsText()}")
    }

    protected fun bearer(token: String) = "Bearer $token"

    protected suspend fun seedGroup(
        participantIds: List<String>,
        creatorId: String = "u1",
        name: String = "Authz Matrix Group",
        chatType: String = "GROUP",
    ): String = ConversationCreationRepository().create(
        participantIds = (participantIds + creatorId).distinct(),
        isGroup = true,
        groupName = name,
        creatorId = creatorId,
        chatType = chatType,
    ).id

    protected suspend fun HttpClient.acceptInviteFor(token: String, chatId: String) {
        val inbox = get("/api/group-invitations") { header(HttpHeaders.Authorization, bearer(token)) }
        assertEquals(HttpStatusCode.OK, inbox.status, inbox.bodyAsText())
        val inviteId = json.parseToJsonElement(inbox.bodyAsText()).jsonArray
            .map { it.jsonObject }
            .firstOrNull { it.string("chatId") == chatId }
            ?.get("id")?.jsonPrimitive?.content
            ?: error("未找到 chatId=$chatId 的邀请: ${inbox.bodyAsText()}")
        val accept = post("/api/group-invitations/$inviteId/accept") {
            header(HttpHeaders.Authorization, bearer(token))
        }
        assertEquals(HttpStatusCode.OK, accept.status, accept.bodyAsText())
    }

    protected suspend fun HttpClient.promoteToAdmin(ownerToken: String, chatId: String, userId: String) {
        val response = putJson("/api/chats/$chatId/members/$userId/role", ownerToken, """{"role":"ADMIN"}""")
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
    }

    protected fun suspendUser(userId: String, until: Long = System.currentTimeMillis() + 3_600_000L) {
        transaction {
            Users.update({ Users.id eq userId }) { it[suspendedUntil] = until }
        }
    }

    /** 种「已确认且有完整密钥包」的设备，并把该用户现有登录会话绑到设备 1。 */
    protected fun bindDevices(vararg userIds: String, deviceId: Int = 1) {
        transaction {
            userIds.forEach { userId ->
                com.maodouchat.server.db.SignalDevices.insert {
                    it[com.maodouchat.server.db.SignalDevices.userId] = userId
                    it[com.maodouchat.server.db.SignalDevices.deviceId] = deviceId
                    it[deviceName] = "$userId-$deviceId"
                    it[status] = "CONFIRMED"
                    it[confirmedAt] = 1L
                    it[confirmedByDeviceId] = deviceId
                    it[createdAt] = 1L
                    it[lastSeenAt] = 1L
                }
                listOf("identity_key", "registration_id", "signed_pre_key", "signed_pre_key_signature")
                    .forEach { keyType ->
                        com.maodouchat.server.db.SignalKeys.insert {
                            it[id] = "$userId-$deviceId-$keyType"
                            it[com.maodouchat.server.db.SignalKeys.userId] = userId
                            it[com.maodouchat.server.db.SignalKeys.deviceId] = deviceId
                            it[com.maodouchat.server.db.SignalKeys.keyType] = keyType
                            it[keyData] = "x"
                            it[createdAt] = 1L
                        }
                    }
                com.maodouchat.server.db.AuthSessions.update(
                    { com.maodouchat.server.db.AuthSessions.userId eq userId },
                ) {
                    it[com.maodouchat.server.db.AuthSessions.signalDeviceId] = deviceId
                }
            }
        }
    }

    protected suspend fun HttpClient.postJson(path: String, token: String, body: String): HttpResponse =
        post(path) {
            header(HttpHeaders.Authorization, bearer(token))
            contentType(ContentType.Application.Json)
            setBody(body)
        }

    protected suspend fun HttpClient.putJson(path: String, token: String, body: String): HttpResponse =
        put(path) {
            header(HttpHeaders.Authorization, bearer(token))
            contentType(ContentType.Application.Json)
            setBody(body)
        }

    protected suspend fun HttpClient.getAuth(path: String, token: String): HttpResponse =
        get(path) { header(HttpHeaders.Authorization, bearer(token)) }

    protected suspend fun HttpClient.deleteAuth(path: String, token: String): HttpResponse =
        delete(path) { header(HttpHeaders.Authorization, bearer(token)) }

    protected fun JsonObject.string(field: String): String? = this[field]?.jsonPrimitive?.contentOrNull

    protected fun bodyJson(text: String): JsonObject = json.parseToJsonElement(text).jsonObject

    protected fun bodyArray(text: String) = json.parseToJsonElement(text).jsonArray

    protected fun JsonObject.code(): String? = string("code")

    protected suspend fun HttpClient.expect(response: HttpResponse, expected: HttpStatusCode, label: String) {
        if (response.status != expected) {
            val detail = runCatching { response.bodyAsText() }.getOrElse { "<binary body>" }
            assertEquals(expected, response.status, "$label => ${response.status} $detail")
        }
    }
}
