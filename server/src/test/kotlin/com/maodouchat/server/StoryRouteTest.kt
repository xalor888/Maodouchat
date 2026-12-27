package com.maodouchat.server

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.Friendships
import com.maodouchat.server.db.Stories
import com.maodouchat.server.db.StoryCloseFriends
import com.maodouchat.server.db.StoryViews
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.model.WsMessage
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureRouting
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureSockets
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.SignalingRepository
import com.maodouchat.server.repository.StoryRepository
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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StoryRouteTest {

    private val json = Json { ignoreUnknownKeys = true }

    private data class RegisteredUser(val id: String, val token: String)

    private fun Application.moduleUnderTest() {
        System.setProperty(
            "DATABASE_URL",
            "jdbc:h2:mem:story-route-${counter.incrementAndGet()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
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

    private suspend fun HttpClient.register(name: String, email: String): RegisteredUser {
        val response = post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"$name","email":"$email","password":"password123"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        val obj = json.parseToJsonElement(response.bodyAsText()).jsonObject
        return RegisteredUser(
            id = obj["userId"]!!.jsonPrimitive.content,
            token = obj["token"]!!.jsonPrimitive.content,
        )
    }

    private fun addFriendship(userA: String, userB: String) {
        val low = minOf(userA, userB)
        val high = maxOf(userA, userB)
        transaction {
            Friendships.insert {
                it[userLowId] = low
                it[userHighId] = high
                it[createdAt] = System.currentTimeMillis()
            }
        }
    }

    private suspend fun HttpClient.getStoryFeed(token: String): JsonObject {
        val response = get("/api/stories") {
            header(HttpHeaders.Authorization, "Bearer $token")
        }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        return json.parseToJsonElement(response.bodyAsText()).jsonObject
    }

    private fun JsonObject.storyIds(): Set<String> =
        this["stories"]!!.jsonArray.mapTo(linkedSetOf()) { it.jsonObject["id"]!!.jsonPrimitive.content }

    private fun JsonObject.storyById(storyId: String): JsonObject =
        this["stories"]!!.jsonArray
            .map { it.jsonObject }
            .first { it["id"]!!.jsonPrimitive.content == storyId }

    @Test
    fun `enforces privacy close friends blocks view counts expiry purge and account deletion`() = testApplication {
        application { moduleUnderTest() }
        val alice = client.register("Alice", "story_alice@example.com")
        val contact = client.register("Bob", "story_bob@example.com")
        val closeFriend = client.register("Carol", "story_carol@example.com")
        val stranger = client.register("Dave", "story_dave@example.com")
        addFriendship(alice.id, contact.id)
        addFriendship(alice.id, closeFriend.id)

        val setCf = client.put("/api/stories/close-friends") {
            header(HttpHeaders.Authorization, "Bearer ${alice.token}")
            contentType(ContentType.Application.Json)
            setBody("""{"friendIds":["${closeFriend.id}","${alice.id}","missing-user"]}""")
        }
        assertEquals(HttpStatusCode.OK, setCf.status, setCf.bodyAsText())
        val savedCf = json.parseToJsonElement(setCf.bodyAsText()).jsonObject["friendIds"]!!.jsonArray
            .map { it.jsonPrimitive.content }
        assertEquals(listOf(closeFriend.id), savedCf)

        suspend fun publish(text: String, privacy: String, preset: String = "sunset"): String {
            val resp = client.post("/api/stories") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                contentType(ContentType.Application.Json)
                setBody(
                    """{"text":"$text","caption":"cap","backgroundPresetId":"$preset","privacy":"$privacy","ttlHours":24}""",
                )
            }
            assertEquals(HttpStatusCode.Created, resp.status, resp.bodyAsText())
            return json.parseToJsonElement(resp.bodyAsText()).jsonObject["id"]!!.jsonPrimitive.content
        }

        val everyoneId = publish("everyone", "EVERYONE", "ocean")
        val contactsId = publish("contacts", "CONTACTS", "sunset")
        val closeId = publish("close", "CLOSE_FRIENDS", "forest")
        val onlyMeId = publish("private", "ONLY_ME", "slate")

        assertEquals(
            setOf(everyoneId, contactsId, closeId, onlyMeId),
            client.getStoryFeed(alice.token).storyIds(),
        )
        assertEquals(
            setOf(everyoneId, contactsId),
            client.getStoryFeed(contact.token).storyIds(),
        )
        assertEquals(
            setOf(everyoneId, contactsId, closeId),
            client.getStoryFeed(closeFriend.token).storyIds(),
        )
        assertEquals(
            setOf(everyoneId),
            client.getStoryFeed(stranger.token).storyIds(),
        )
        assertNull(client.getStoryFeed(contact.token).storyById(contactsId)["viewCount"])

        val unauthorizedView = client.post("/api/stories/$closeId/view") {
            header(HttpHeaders.Authorization, "Bearer ${contact.token}")
        }
        assertEquals(HttpStatusCode.NotFound, unauthorizedView.status)
        assertTrue(unauthorizedView.bodyAsText().contains("STORY_NOT_FOUND"))

        val validView = client.post("/api/stories/$closeId/view") {
            header(HttpHeaders.Authorization, "Bearer ${closeFriend.token}")
        }
        assertEquals(HttpStatusCode.OK, validView.status, validView.bodyAsText())
        val dupView = client.post("/api/stories/$closeId/view") {
            header(HttpHeaders.Authorization, "Bearer ${closeFriend.token}")
        }
        assertEquals(HttpStatusCode.OK, dupView.status, dupView.bodyAsText())

        val authorFeedAfterView = client.getStoryFeed(alice.token)
        assertEquals(1, authorFeedAfterView.storyById(closeId)["viewCount"]!!.jsonPrimitive.int)
        val cfFeedAfterView = client.getStoryFeed(closeFriend.token)
        assertTrue(closeId in cfFeedAfterView["viewedStoryIds"]!!.jsonArray.map { it.jsonPrimitive.content })

        val authorSelfView = client.post("/api/stories/$closeId/view") {
            header(HttpHeaders.Authorization, "Bearer ${alice.token}")
        }
        assertEquals(HttpStatusCode.OK, authorSelfView.status)
        val authorFeedAfterSelfView = client.getStoryFeed(alice.token)
        assertEquals(1, authorFeedAfterSelfView.storyById(closeId)["viewCount"]!!.jsonPrimitive.int)
        assertTrue(closeId in authorFeedAfterSelfView["viewedStoryIds"]!!.jsonArray.map { it.jsonPrimitive.content })

        val clearCf = client.put("/api/stories/close-friends") {
            header(HttpHeaders.Authorization, "Bearer ${alice.token}")
            contentType(ContentType.Application.Json)
            setBody("""{"friendIds":[]}""")
        }
        assertEquals(HttpStatusCode.OK, clearCf.status)
        assertFalse(closeId in client.getStoryFeed(closeFriend.token).storyIds())

        val tightenPrivacy = client.put("/api/stories/$contactsId/privacy") {
            header(HttpHeaders.Authorization, "Bearer ${alice.token}")
            contentType(ContentType.Application.Json)
            setBody("""{"privacy":"ONLY_ME"}""")
        }
        assertEquals(HttpStatusCode.OK, tightenPrivacy.status, tightenPrivacy.bodyAsText())
        assertFalse(contactsId in client.getStoryFeed(contact.token).storyIds())

        val forbiddenDelete = client.delete("/api/stories/$everyoneId") {
            header(HttpHeaders.Authorization, "Bearer ${contact.token}")
        }
        assertEquals(HttpStatusCode.Forbidden, forbiddenDelete.status)
        assertTrue(forbiddenDelete.bodyAsText().contains("STORY_FORBIDDEN"))

        val blockResp = client.post("/api/users/block/${stranger.id}") {
            header(HttpHeaders.Authorization, "Bearer ${alice.token}")
        }
        assertEquals(HttpStatusCode.OK, blockResp.status)
        assertTrue(client.getStoryFeed(stranger.token).storyIds().isEmpty())

        val deleteResp = client.delete("/api/stories/$onlyMeId") {
            header(HttpHeaders.Authorization, "Bearer ${alice.token}")
        }
        assertEquals(HttpStatusCode.OK, deleteResp.status)
        assertFalse(onlyMeId in client.getStoryFeed(alice.token).storyIds())

        val past = System.currentTimeMillis() - 10_000L
        transaction {
            Stories.update({ Stories.id eq closeId }) {
                it[expiresAt] = past
            }
        }
        assertFalse(closeId in client.getStoryFeed(alice.token).storyIds())
        assertEquals(1, StoryRepository().purgeExpiredStories())
        transaction {
            assertTrue(Stories.selectAll().where { Stories.id eq closeId }.empty())
            assertTrue(StoryViews.selectAll().where { StoryViews.storyId eq closeId }.empty())
        }

        val deleteAccount = client.delete("/api/users/me") {
            header(HttpHeaders.Authorization, "Bearer ${alice.token}")
            contentType(ContentType.Application.Json)
            setBody("""{"password":"password123"}""")
        }
        assertEquals(HttpStatusCode.OK, deleteAccount.status, deleteAccount.bodyAsText())
        transaction {
            assertTrue(Stories.selectAll().where { Stories.authorId eq alice.id }.empty())
            assertTrue(StoryViews.selectAll().where { StoryViews.viewerId eq alice.id }.empty())
            assertTrue(StoryCloseFriends.selectAll().where { StoryCloseFriends.ownerId eq alice.id }.empty())
        }
    }

    @Test
    fun `broadcasts lightweight stories changed hint without story plaintext`() = testApplication {
        application { moduleUnderTest() }
        val alice = client.register("Alice", "story_ws_alice@example.com")
        val bob = client.register("Bob", "story_ws_bob@example.com")
        addFriendship(alice.id, bob.id)

        val wsClient = createClient { install(WebSockets) }
        wsClient.webSocket(
            request = {
                url("/ws")
                header(HttpHeaders.Authorization, "Bearer ${bob.token}")
            },
        ) {
            val created = this@testApplication.client.post("/api/stories") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                contentType(ContentType.Application.Json)
                setBody("""{"text":"secret-body-text","privacy":"CONTACTS","ttlHours":24}""")
            }
            assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())

            val signal = withTimeout(10_000L) {
                while (true) {
                    val frame = incoming.receive()
                    if (frame !is Frame.Text) continue
                    val outer = json.decodeFromString<WsMessage>(frame.readText())
                    if (outer.type != "STORIES_CHANGED") continue
                    val payload = json.parseToJsonElement(outer.payload).jsonObject
                    return@withTimeout payload
                }
                error("unreachable")
            }
            assertEquals(setOf("authorId"), signal.keys)
            assertEquals(alice.id, signal["authorId"]!!.jsonPrimitive.content)
            assertFalse(signal.toString().contains("secret-body-text"))
        }
    }

    @Test
    fun `validates all story error codes and enforces per author limit and rate limit`() = testApplication {
        application { moduleUnderTest() }
        val alice = client.register("Alice", "story_err_alice@example.com")

        suspend fun postStory(text: String, caption: String = "", privacy: String = "CONTACTS", ttl: Int = 24) =
            client.post("/api/stories") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                contentType(ContentType.Application.Json)
                setBody(
                    buildJsonObject {
                        put("text", text)
                        put("caption", caption)
                        put("privacy", privacy)
                        put("ttlHours", ttl)
                    }.toString(),
                )
            }

        val blank = postStory("   ")
        assertEquals(HttpStatusCode.BadRequest, blank.status)
        assertTrue(blank.bodyAsText().contains("STORY_BLANK_TEXT"))

        val tooLong = postStory("a".repeat(StoryRepository.MAX_TEXT_LENGTH + 1))
        assertEquals(HttpStatusCode.BadRequest, tooLong.status)
        assertTrue(tooLong.bodyAsText().contains("STORY_TEXT_TOO_LONG"))

        val captionTooLong = postStory("ok", caption = "c".repeat(StoryRepository.MAX_CAPTION_LENGTH + 1))
        assertEquals(HttpStatusCode.BadRequest, captionTooLong.status)
        assertTrue(captionTooLong.bodyAsText().contains("STORY_CAPTION_TOO_LONG"))

        val invalidExpiry = postStory("ok", ttl = 7)
        assertEquals(HttpStatusCode.BadRequest, invalidExpiry.status)
        assertTrue(invalidExpiry.bodyAsText().contains("STORY_INVALID_EXPIRY"))

        val invalidPrivacy = postStory("ok", privacy = "PUBLIC_ALL")
        assertEquals(HttpStatusCode.BadRequest, invalidPrivacy.status)
        assertTrue(invalidPrivacy.bodyAsText().contains("STORY_INVALID_PRIVACY"))

        val tooManyCloseFriends = client.put("/api/stories/close-friends") {
            header(HttpHeaders.Authorization, "Bearer ${alice.token}")
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    put(
                        "friendIds",
                        buildJsonArray {
                            repeat(StoryRepository.MAX_CLOSE_FRIENDS + 1) { index ->
                                add(JsonPrimitive("friend_$index"))
                            }
                        },
                    )
                }.toString(),
            )
        }
        assertEquals(HttpStatusCode.BadRequest, tooManyCloseFriends.status)
        assertTrue(tooManyCloseFriends.bodyAsText().contains("STORY_CLOSE_FRIENDS_TOO_MANY"))

        val storyRepo = StoryRepository()
        val nowMs = System.currentTimeMillis()
        repeat(StoryRepository.MAX_STORIES_PER_AUTHOR) { index ->
            storyRepo.createStory(
                authorId = alice.id,
                text = "seed $index",
                nowMs = nowMs + index,
            )
        }
        val limitHit = postStory("one too many")
        assertEquals(HttpStatusCode.Conflict, limitHit.status)
        assertTrue(limitHit.bodyAsText().contains("STORY_LIMIT_REACHED"))

        var sawRateLimited = false
        repeat(25) {
            val resp = postStory("rate $it")
            if (resp.status == HttpStatusCode.TooManyRequests && resp.bodyAsText().contains("RATE_LIMITED")) {
                sawRateLimited = true
            }
        }
        assertTrue(sawRateLimited)
    }

    private companion object {
        val counter = AtomicInteger()
    }
}
