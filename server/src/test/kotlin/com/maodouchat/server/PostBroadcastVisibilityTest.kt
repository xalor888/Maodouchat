package com.maodouchat.server

import com.maodouchat.server.config.AdminAccess
import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.model.WsMessage
import com.maodouchat.server.plugins.ConnectionRegistry
import com.maodouchat.server.plugins.configureAdminContentWriteRoutes
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureRouting
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureSockets
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.SignalingRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.service.CallInviteRateLimiter
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.delete
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.application.Application
import io.ktor.server.auth.authenticate
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.sql.Database
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * P1-SRV-12：POST_DELETED / POST_COMMENTS_CHANGED 必须按动态可见性与双向拉黑过滤，
 * 不得向全服在线用户广播 postId（PRIVATE/CONTACTS 存在性泄露、PUBLIC 越过拉黑）。
 */
class PostBroadcastVisibilityTest {

    private val json = Json { ignoreUnknownKeys = true }

    private data class TestUser(val id: String, val token: String)

    private val postEventTypes = setOf("POST_DELETED", "POST_COMMENTS_CHANGED")

    private fun Application.moduleUnderTest(withAdminContentWrite: Boolean = false) {
        System.setProperty(
            "DATABASE_URL",
            "jdbc:h2:mem:post-broadcast-visibility-${UUID.randomUUID()};DB_CLOSE_DELAY=-1"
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
        if (withAdminContentWrite) {
            routing {
                authenticate("auth-jwt") {
                    configureAdminContentWriteRoutes(postRepo)
                }
            }
        }
    }

    private suspend fun HttpClient.register(name: String, email: String): TestUser {
        val resp = post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"$name","email":"$email","password":"password123"}""")
        }
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        val body = json.parseToJsonElement(resp.bodyAsText()).jsonObject
        return TestUser(
            id = body.getValue("userId").jsonPrimitive.content,
            token = body.getValue("token").jsonPrimitive.content,
        )
    }

    private suspend fun HttpClient.makeFriends(from: TestUser, to: TestUser) {
        val request = post("/api/friends/requests") {
            header(HttpHeaders.Authorization, "Bearer ${from.token}")
            contentType(ContentType.Application.Json)
            setBody("""{"toUserId":"${to.id}"}""")
        }
        assertEquals(HttpStatusCode.Created, request.status, request.bodyAsText())
        val requestId = json.parseToJsonElement(request.bodyAsText()).jsonObject.getValue("id").jsonPrimitive.content
        val accept = post("/api/friends/requests/$requestId/accept") {
            header(HttpHeaders.Authorization, "Bearer ${to.token}")
        }
        assertEquals(HttpStatusCode.OK, accept.status, accept.bodyAsText())
    }

    private suspend fun HttpClient.block(blocker: TestUser, blocked: TestUser) {
        val resp = post("/api/users/block/${blocked.id}") {
            header(HttpHeaders.Authorization, "Bearer ${blocker.token}")
        }
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
    }

    private suspend fun HttpClient.createPost(author: TestUser, visibility: String, content: String): String {
        val resp = post("/api/posts") {
            header(HttpHeaders.Authorization, "Bearer ${author.token}")
            contentType(ContentType.Application.Json)
            setBody("""{"content":"$content","visibility":"$visibility","useDefaultVisibility":false}""")
        }
        assertEquals(HttpStatusCode.Created, resp.status, resp.bodyAsText())
        return json.parseToJsonElement(resp.bodyAsText()).jsonObject.getValue("id").jsonPrimitive.content
    }

    private suspend fun HttpClient.createComment(author: TestUser, postId: String, content: String): String {
        val resp = post("/api/posts/$postId/comments") {
            header(HttpHeaders.Authorization, "Bearer ${author.token}")
            contentType(ContentType.Application.Json)
            setBody("""{"content":"$content"}""")
        }
        assertEquals(HttpStatusCode.Created, resp.status, resp.bodyAsText())
        return json.parseToJsonElement(resp.bodyAsText()).jsonObject.getValue("id").jsonPrimitive.content
    }

    private suspend fun HttpClient.deletePostAsAuthor(author: TestUser, postId: String) {
        val resp = delete("/api/posts/$postId") {
            header(HttpHeaders.Authorization, "Bearer ${author.token}")
        }
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
    }

    /**
     * 同时建立多个真实 WS 连接，触发动作后收集每个用户收到的目标动态事件。
     * 先等预期收件人拿到全部预期事件，再静默一段窗口，让错误投递也有机会暴露出来。
     */
    private suspend fun ApplicationTestBuilder.observePostEvents(
        users: List<TestUser>,
        postId: String,
        expectedRecipients: Set<String>,
        expectedEvents: Set<String>,
        trigger: suspend () -> Unit,
    ): Map<String, Set<String>> {
        val wsClient = createClient { install(WebSockets) }
        val received = ConcurrentHashMap<String, MutableSet<String>>()
        try {
            val result = coroutineScope {
                val jobs = users.map { user ->
                    async {
                        wsClient.webSocket(
                            request = {
                                url("/ws")
                                header(HttpHeaders.Authorization, "Bearer ${user.token}")
                            }
                        ) {
                            for (frame in incoming) {
                                if (frame !is Frame.Text) continue
                                val outer = try {
                                    json.decodeFromString<WsMessage>(frame.readText())
                                } catch (_: Exception) {
                                    continue
                                }
                                if (outer.type !in postEventTypes) continue
                                val signalPostId = try {
                                    json.parseToJsonElement(outer.payload).jsonObject["postId"]?.jsonPrimitive?.content
                                } catch (_: Exception) {
                                    null
                                }
                                if (signalPostId != postId) continue
                                received.computeIfAbsent(user.id) { ConcurrentHashMap.newKeySet() }.add(outer.type)
                            }
                        }
                    }
                }
                try {
                    val registered = withTimeoutOrNull(10_000L) {
                        while (!users.all { !ConnectionRegistry.onlineUsers[it.id].isNullOrEmpty() }) delay(20)
                        true
                    }
                    assertTrue(registered == true, "WebSocket 未在 10s 内全部注册：${ConnectionRegistry.onlineUsers.keys}")

                    trigger()

                    withTimeoutOrNull(10_000L) {
                        while (expectedRecipients.any { uid ->
                                !(received[uid]?.containsAll(expectedEvents) ?: false)
                            }
                        ) {
                            delay(20)
                        }
                    }
                    delay(800)
                    users.associate { it.id to (received[it.id]?.toSet() ?: emptySet()) }
                } finally {
                    jobs.forEach { it.cancelAndJoin() }
                }
            }
            return result
        } finally {
            wsClient.close()
            withTimeoutOrNull(5_000L) {
                while (users.any { !ConnectionRegistry.onlineUsers[it.id].isNullOrEmpty() }) delay(20)
            }
        }
    }

    @Test
    fun `private post events only reach the author`() = testApplication {
        application { moduleUnderTest() }
        val author = client.register("PrivateAuthor", "private_author@example.com")
        val friend = client.register("PrivateFriend", "private_friend@example.com")
        val stranger = client.register("PrivateStranger", "private_stranger@example.com")
        client.makeFriends(author, friend)
        val postId = client.createPost(author, "PRIVATE", "private-body")

        val events = observePostEvents(
            users = listOf(author, friend, stranger),
            postId = postId,
            expectedRecipients = setOf(author.id),
            expectedEvents = setOf("POST_COMMENTS_CHANGED", "POST_DELETED"),
        ) {
            client.createComment(author, postId, "private-comment")
            client.deletePostAsAuthor(author, postId)
        }

        assertEquals(
            setOf("POST_COMMENTS_CHANGED", "POST_DELETED"),
            events[author.id].orEmpty(),
            "PRIVATE 动态作者必须收到删除与评论变更事件"
        )
        assertEquals(emptySet<String>(), events[friend.id].orEmpty(), "PRIVATE 动态不得发给好友")
        assertEquals(emptySet<String>(), events[stranger.id].orEmpty(), "PRIVATE 动态不得发给陌生人")
    }

    @Test
    fun `contacts post events reach author and non-blocked contacts only`() = testApplication {
        application { moduleUnderTest() }
        val author = client.register("ContactsAuthor", "contacts_author@example.com")
        val friend = client.register("ContactsFriend", "contacts_friend@example.com")
        val stranger = client.register("ContactsStranger", "contacts_stranger@example.com")
        val blockedContact = client.register("ContactsBlocked", "contacts_blocked@example.com")
        client.makeFriends(author, friend)
        // 先建 1:1 聊天使其成为联系人，再拉黑：联系人路径仍必须剔除双向拉黑。
        val chat = client.post("/api/chats") {
            header(HttpHeaders.Authorization, "Bearer ${author.token}")
            contentType(ContentType.Application.Json)
            setBody("""{"participantIds":["${blockedContact.id}"],"isGroup":false}""")
        }
        assertEquals(HttpStatusCode.Created, chat.status, chat.bodyAsText())
        client.block(author, blockedContact)
        val postId = client.createPost(author, "CONTACTS", "contacts-body")

        val events = observePostEvents(
            users = listOf(author, friend, stranger, blockedContact),
            postId = postId,
            expectedRecipients = setOf(author.id, friend.id),
            expectedEvents = setOf("POST_COMMENTS_CHANGED", "POST_DELETED"),
        ) {
            client.createComment(author, postId, "contacts-comment")
            client.deletePostAsAuthor(author, postId)
        }

        val expected = setOf("POST_COMMENTS_CHANGED", "POST_DELETED")
        assertEquals(expected, events[author.id].orEmpty(), "CONTACTS 动态作者必须收到事件")
        assertEquals(expected, events[friend.id].orEmpty(), "CONTACTS 动态非拉黑好友必须收到事件")
        assertEquals(emptySet<String>(), events[stranger.id].orEmpty(), "CONTACTS 动态陌生人不得收到")
        assertEquals(emptySet<String>(), events[blockedContact.id].orEmpty(), "CONTACTS 动态拉黑者不得收到")
    }

    @Test
    fun `public post events exclude users blocked either way`() = testApplication {
        application { moduleUnderTest() }
        val author = client.register("PublicAuthor", "public_author@example.com")
        val normal = client.register("PublicNormal", "public_normal@example.com")
        val blockedByAuthor = client.register("PublicBlockedByAuthor", "public_blocked_by_author@example.com")
        val blocker = client.register("PublicBlocker", "public_blocker@example.com")
        client.block(author, blockedByAuthor)
        client.block(blocker, author)
        val postId = client.createPost(author, "PUBLIC", "public-body")

        val events = observePostEvents(
            users = listOf(author, normal, blockedByAuthor, blocker),
            postId = postId,
            expectedRecipients = setOf(author.id, normal.id),
            expectedEvents = setOf("POST_COMMENTS_CHANGED", "POST_DELETED"),
        ) {
            client.createComment(author, postId, "public-comment")
            client.deletePostAsAuthor(author, postId)
        }

        val expected = setOf("POST_COMMENTS_CHANGED", "POST_DELETED")
        assertEquals(expected, events[author.id].orEmpty(), "PUBLIC 动态作者本人也必须收到事件")
        assertEquals(expected, events[normal.id].orEmpty(), "PUBLIC 动态普通在线用户必须收到事件")
        assertEquals(emptySet<String>(), events[blockedByAuthor.id].orEmpty(), "被作者拉黑者不得收到 PUBLIC 动态事件")
        assertEquals(emptySet<String>(), events[blocker.id].orEmpty(), "拉黑作者者不得收到 PUBLIC 动态事件")
    }

    @Test
    fun `admin content deletion uses pre-delete visibility snapshot`() = testApplication {
        application { moduleUnderTest(withAdminContentWrite = true) }
        val author = client.register("AdminDeleteAuthor", "admin_delete_author@example.com")
        val viewer = client.register("AdminDeleteViewer", "admin_delete_viewer@example.com")
        val admin = client.register("AdminDeleteModerator", "admin_delete_moderator@example.com")
        val postId = client.createPost(author, "PRIVATE", "admin-deletes-private")
        val commentId = client.createComment(author, postId, "admin-delete-comment")
        AdminAccess.grantAdmin(admin.id)
        try {
            val events = observePostEvents(
                users = listOf(author, viewer),
                postId = postId,
                expectedRecipients = setOf(author.id),
                expectedEvents = setOf("POST_COMMENTS_CHANGED", "POST_DELETED"),
            ) {
                val commentDeleted = client.delete("/comments/$commentId") {
                    header(HttpHeaders.Authorization, "Bearer ${admin.token}")
                }
                assertEquals(HttpStatusCode.OK, commentDeleted.status, commentDeleted.bodyAsText())
                val postDeleted = client.delete("/posts/$postId") {
                    header(HttpHeaders.Authorization, "Bearer ${admin.token}")
                }
                assertEquals(HttpStatusCode.OK, postDeleted.status, postDeleted.bodyAsText())
            }

            assertEquals(
                setOf("POST_COMMENTS_CHANGED", "POST_DELETED"),
                events[author.id].orEmpty(),
                "管理端删除 PRIVATE 动态/评论后作者仍应收到事件（删除前快照）"
            )
            assertEquals(
                emptySet<String>(),
                events[viewer.id].orEmpty(),
                "管理端删除 PRIVATE 动态/评论不得向无关在线用户广播"
            )
        } finally {
            AdminAccess.revokeAdmin(admin.id)
        }
    }
}
