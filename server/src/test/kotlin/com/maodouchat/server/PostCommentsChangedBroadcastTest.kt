package com.maodouchat.server

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.model.WsMessage
import com.maodouchat.server.plugins.configureRouting
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureSockets
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.SignalingRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.service.CallInviteRateLimiter
import io.ktor.client.request.header
import io.ktor.client.request.delete
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.statement.bodyAsText
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.server.application.Application
import io.ktor.server.testing.testApplication
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.sql.Database
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 评论增删改必须广播 POST_COMMENTS_CHANGED：作者主页/详情页靠它收敛评论数，
 * 否则外部删除评论后页面会一直显示快照里的旧计数。
 *
 * 用例走真实 WS：第二个在线客户端（不是操作者）必须收到「只带 postId」的帧。
 */
class PostCommentsChangedBroadcastTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun Application.moduleUnderTest() {
        System.setProperty(
            "DATABASE_URL",
            "jdbc:h2:mem:post-comments-changed-${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1"
        )
        System.setProperty("DATABASE_DRIVER", "org.h2.Driver")
        System.setProperty("JWT_SECRET", "test-secret-12345678901234567890")
        System.setProperty("AUTH_RATE_LIMIT_PER_MINUTE", "1000")
        Database.connect(ServerConfig.databaseUrl, driver = ServerConfig.databaseDriver)
        initDatabase()
        val userRepo = UserRepository()
        val postRepo = PostRepository()
        configureAuthentication()
        configureSerialization()
        configureStatusPages()
        val signalingRepo = SignalingRepository()
        val callInviteRateLimiter = CallInviteRateLimiter()
        configureSockets(userRepo, signalingRepo = signalingRepo, callInviteRateLimiter = callInviteRateLimiter)
        configureRouting(
            userRepo,
            postRepo,
            FakeAiGateway(),
            signalingRepo = signalingRepo,
            callInviteRateLimiter = callInviteRateLimiter,
        )
    }

    private suspend fun io.ktor.client.HttpClient.register(name: String, email: String): String {
        val resp = post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"$name","email":"$email","password":"password123"}""")
        }
        assertEquals(io.ktor.http.HttpStatusCode.OK, resp.status, resp.bodyAsText())
        return json.parseToJsonElement(resp.bodyAsText()).jsonObject["token"]!!.jsonPrimitive.content
    }

    @Test
    fun `other online client receives postId-only signal after a comment is deleted`() = testApplication {
        application { moduleUnderTest() }
        val authorToken = client.register("Author", "comments_author@example.com")
        val viewerToken = client.register("Viewer", "comments_viewer@example.com")

        val created = client.post("/api/posts") {
            header(HttpHeaders.Authorization, "Bearer $authorToken")
            contentType(ContentType.Application.Json)
            setBody("""{"content":"post-body","visibility":"PUBLIC","useDefaultVisibility":false}""")
        }
        assertEquals(io.ktor.http.HttpStatusCode.Created, created.status, created.bodyAsText())
        val postId = json.parseToJsonElement(created.bodyAsText()).jsonObject["id"]!!.jsonPrimitive.content

        val wsClient = createClient { install(WebSockets) }
        wsClient.webSocket(
            request = {
                url("/ws")
                header(HttpHeaders.Authorization, "Bearer $viewerToken")
            }
        ) {
            // 在线后才能收到 fanout（WS 事件不重放历史）：先建评论，再删评论，两条都要到。
            val comment = this@testApplication.client.post("/api/posts/$postId/comments") {
                header(HttpHeaders.Authorization, "Bearer $authorToken")
                contentType(ContentType.Application.Json)
                setBody("""{"content":"first-comment"}""")
            }
            assertEquals(io.ktor.http.HttpStatusCode.Created, comment.status, comment.bodyAsText())
            val commentId = json.parseToJsonElement(comment.bodyAsText()).jsonObject["id"]!!.jsonPrimitive.content

            assertCommentsChanged(postId, "发表评论")

            val deleted = this@testApplication.client.delete("/api/posts/$postId/comments/$commentId") {
                header(HttpHeaders.Authorization, "Bearer $authorToken")
            }
            assertEquals(io.ktor.http.HttpStatusCode.OK, deleted.status, deleted.bodyAsText())

            assertCommentsChanged(postId, "删除评论")
        }
    }

    private data class CommentSignal(val postId: String, val keys: Set<String>)

    private suspend fun io.ktor.websocket.WebSocketSession.assertCommentsChanged(postId: String, what: String) {
        val signal = drainUntilCommentsChanged()
        assertEquals(postId, signal.postId, "$what 后必须广播对应的 postId")
        assertEquals(setOf("postId"), signal.keys, "$what 的载荷不得夹带评论正文")
    }

    /** 收到 POST_COMMENTS_CHANGED 时返回其载荷；其余帧（如 PONG/presence）跳过。 */
    private suspend fun io.ktor.websocket.WebSocketSession.drainUntilCommentsChanged(): CommentSignal = withTimeout(10_000L) {
        while (true) {
            val frame = incoming.receive()
            if (frame !is Frame.Text) continue
            val outer = json.decodeFromString<WsMessage>(frame.readText())
            if (outer.type != "POST_COMMENTS_CHANGED") continue
            val payload = json.parseToJsonElement(outer.payload).jsonObject
            val postId = payload["postId"]?.jsonPrimitive?.content.orEmpty()
            return@withTimeout CommentSignal(postId, payload.keys)
        }
        error("unreachable")
    }
}
