package com.maodouchat.server

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.Friendships
import com.maodouchat.server.db.Stories
import com.maodouchat.server.db.StoryCloseFriends
import com.maodouchat.server.db.StoryReactions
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
import com.maodouchat.server.service.FileStorageService
import com.maodouchat.server.service.deleteStoryImage
import com.maodouchat.server.service.deleteStoryImagesForUser
import com.maodouchat.server.service.deleteStoryVideosForUser
import com.maodouchat.server.service.deleteStoryVoicesForUser
import com.maodouchat.server.service.resolveFile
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
import io.ktor.client.statement.readBytes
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
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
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
            assertTrue(StoryReactions.selectAll().where { StoryReactions.viewerId eq alice.id }.empty())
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

    @Test
    fun `supports image story upload, ownership, privacy, sync, quota, rate limit, purge, orphan gc, and account deletion`() = testApplication {
        application { moduleUnderTest() }
        val alice = client.register("Alice", "story_img_alice@example.com")
        val contact = client.register("Bob", "story_img_bob@example.com")
        val closeFriend = client.register("Carol", "story_img_carol@example.com")
        val stranger = client.register("Dave", "story_img_dave@example.com")
        addFriendship(alice.id, contact.id)
        addFriendship(alice.id, closeFriend.id)
        val validBase64 = samplePngBase64(width = 16, height = 24)

        try {
            val badUpload = client.post("/api/stories/images") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                contentType(ContentType.Application.Json)
                setBody(
                    buildJsonObject {
                        put("base64Data", Base64.getEncoder().encodeToString("not-an-image".toByteArray()))
                    }.toString(),
                )
            }
            assertEquals(HttpStatusCode.BadRequest, badUpload.status, badUpload.bodyAsText())
            assertTrue(badUpload.bodyAsText().contains("STORY_INVALID_IMAGE"))

            suspend fun uploadImage(token: String, data: String = validBase64): JsonObject {
                val response = client.post("/api/stories/images") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    contentType(ContentType.Application.Json)
                    setBody(buildJsonObject { put("base64Data", data) }.toString())
                }
                assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
                return json.parseToJsonElement(response.bodyAsText()).jsonObject
            }

            val setCf = client.put("/api/stories/close-friends") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                contentType(ContentType.Application.Json)
                setBody("""{"friendIds":["${closeFriend.id}"]}""")
            }
            assertEquals(HttpStatusCode.OK, setCf.status)

            val uploaded = uploadImage(alice.token)
            val imageUrl = uploaded["imageUrl"]!!.jsonPrimitive.content
            val filename = uploaded["filename"]!!.jsonPrimitive.content
            assertEquals(16, uploaded["width"]!!.jsonPrimitive.int)
            assertEquals(24, uploaded["height"]!!.jsonPrimitive.int)
            assertTrue(FileStorageService.resolveFile("stories", filename)?.isFile == true)

            val bobSteal = client.post("/api/stories") {
                header(HttpHeaders.Authorization, "Bearer ${contact.token}")
                contentType(ContentType.Application.Json)
                setBody(
                    buildJsonObject {
                        put("text", "")
                        put("imageUrl", imageUrl)
                        put("privacy", "EVERYONE")
                        put("ttlHours", 24)
                    }.toString(),
                )
            }
            assertEquals(HttpStatusCode.BadRequest, bobSteal.status)
            assertTrue(bobSteal.bodyAsText().contains("STORY_INVALID_IMAGE"))

            val bobDelete = client.delete("/api/stories/images/$filename") {
                header(HttpHeaders.Authorization, "Bearer ${contact.token}")
            }
            assertEquals(HttpStatusCode.BadRequest, bobDelete.status)
            assertTrue(FileStorageService.resolveFile("stories", filename)?.isFile == true)

            val wsClient = createClient { install(WebSockets) }
            lateinit var storyId: String
            wsClient.webSocket(
                request = {
                    url("/ws")
                    header(HttpHeaders.Authorization, "Bearer ${closeFriend.token}")
                },
            ) {
                val createdResp = this@testApplication.client.post("/api/stories") {
                    header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                    contentType(ContentType.Application.Json)
                    setBody(
                        buildJsonObject {
                            put("text", "")
                            put("caption", "Sunset shot")
                            put("imageUrl", imageUrl)
                            put("privacy", "CLOSE_FRIENDS")
                            put("ttlHours", 24)
                        }.toString(),
                    )
                }
                assertEquals(HttpStatusCode.Created, createdResp.status, createdResp.bodyAsText())
                val createdObj = json.parseToJsonElement(createdResp.bodyAsText()).jsonObject
                storyId = createdObj["id"]!!.jsonPrimitive.content
                assertEquals("IMAGE", createdObj["mediaType"]!!.jsonPrimitive.content)
                assertEquals(imageUrl, createdObj["imageUrl"]!!.jsonPrimitive.content)
                assertEquals(16, createdObj["mediaWidth"]!!.jsonPrimitive.int)
                assertEquals(24, createdObj["mediaHeight"]!!.jsonPrimitive.int)

                val signal = withTimeout(10_000L) {
                    while (true) {
                        val frame = incoming.receive()
                        if (frame !is Frame.Text) continue
                        val outer = json.decodeFromString<WsMessage>(frame.readText())
                        if (outer.type != "STORIES_CHANGED") continue
                        return@withTimeout json.parseToJsonElement(outer.payload).jsonObject
                    }
                    error("unreachable")
                }
                assertEquals(setOf("authorId"), signal.keys)
                assertEquals(alice.id, signal["authorId"]!!.jsonPrimitive.content)
                assertFalse(signal.toString().contains(filename))
            }

            val duplicateClaim = client.post("/api/stories") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                contentType(ContentType.Application.Json)
                setBody(
                    buildJsonObject {
                        put("text", "")
                        put("imageUrl", imageUrl)
                        put("privacy", "CONTACTS")
                        put("ttlHours", 24)
                    }.toString(),
                )
            }
            assertEquals(HttpStatusCode.Conflict, duplicateClaim.status, duplicateClaim.bodyAsText())
            assertTrue(duplicateClaim.bodyAsText().contains("STORY_IMAGE_CONFLICT"))

            val aliceDeleteClaimed = client.delete("/api/stories/images/$filename") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
            }
            assertEquals(HttpStatusCode.NoContent, aliceDeleteClaimed.status)
            assertTrue(FileStorageService.resolveFile("stories", filename)?.isFile == true)

            val ownerImage = client.get("/api/files/story-image/$filename") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
            }
            assertEquals(HttpStatusCode.OK, ownerImage.status)
            assertEquals("private, no-store", ownerImage.headers[HttpHeaders.CacheControl])
            assertEquals("nosniff", ownerImage.headers["X-Content-Type-Options"])
            assertTrue(ownerImage.readBytes().isNotEmpty())

            val cfImage = client.get("/api/files/story-image/$filename") {
                header(HttpHeaders.Authorization, "Bearer ${closeFriend.token}")
            }
            assertEquals(HttpStatusCode.OK, cfImage.status)

            val contactImage = client.get("/api/files/story-image/$filename") {
                header(HttpHeaders.Authorization, "Bearer ${contact.token}")
            }
            assertEquals(HttpStatusCode.Forbidden, contactImage.status)

            val strangerImage = client.get("/api/files/story-image/$filename") {
                header(HttpHeaders.Authorization, "Bearer ${stranger.token}")
            }
            assertEquals(HttpStatusCode.Forbidden, strangerImage.status)

            assertEquals(
                imageUrl,
                client.getStoryFeed(closeFriend.token).storyById(storyId)["imageUrl"]!!.jsonPrimitive.content,
            )

            val clearCf = client.put("/api/stories/close-friends") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                contentType(ContentType.Application.Json)
                setBody("""{"friendIds":[]}""")
            }
            assertEquals(HttpStatusCode.OK, clearCf.status)
            val revokedCfImage = client.get("/api/files/story-image/$filename") {
                header(HttpHeaders.Authorization, "Bearer ${closeFriend.token}")
            }
            assertEquals(HttpStatusCode.Forbidden, revokedCfImage.status)

            val openPrivacy = client.put("/api/stories/$storyId/privacy") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                contentType(ContentType.Application.Json)
                setBody("""{"privacy":"EVERYONE"}""")
            }
            assertEquals(HttpStatusCode.OK, openPrivacy.status)
            assertEquals(
                HttpStatusCode.OK,
                client.get("/api/files/story-image/$filename") {
                    header(HttpHeaders.Authorization, "Bearer ${contact.token}")
                }.status,
            )

            val blockResp = client.post("/api/users/block/${stranger.id}") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
            }
            assertEquals(HttpStatusCode.OK, blockResp.status)
            assertEquals(
                HttpStatusCode.Forbidden,
                client.get("/api/files/story-image/$filename") {
                    header(HttpHeaders.Authorization, "Bearer ${stranger.token}")
                }.status,
            )

            val staleUpload = uploadImage(alice.token)
            val staleFilename = staleUpload["filename"]!!.jsonPrimitive.content
            val staleFile = FileStorageService.resolveFile("stories", staleFilename)
            assertNotNull(staleFile)
            assertTrue(staleFile.setLastModified(System.currentTimeMillis() - 2L * StoryRepository.STORY_IMAGE_ORPHAN_GRACE_MS))
            assertTrue(StoryRepository().deleteStaleUnreferencedImages() >= 1)
            assertFalse(staleFile.exists())
            assertTrue(FileStorageService.resolveFile("stories", filename)?.isFile == true)

            val deleteStoryResp = client.delete("/api/stories/$storyId") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
            }
            assertEquals(HttpStatusCode.OK, deleteStoryResp.status)
            assertFalse(FileStorageService.resolveFile("stories", filename)?.exists() == true)
            assertEquals(
                HttpStatusCode.NotFound,
                client.get("/api/files/story-image/$filename") {
                    header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                }.status,
            )

            val expUpload = uploadImage(alice.token)
            val expUrl = expUpload["imageUrl"]!!.jsonPrimitive.content
            val expFilename = expUpload["filename"]!!.jsonPrimitive.content
            val expCreate = client.post("/api/stories") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                contentType(ContentType.Application.Json)
                setBody(
                    buildJsonObject {
                        put("text", "expiring")
                        put("imageUrl", expUrl)
                        put("privacy", "CONTACTS")
                        put("ttlHours", 24)
                    }.toString(),
                )
            }
            assertEquals(HttpStatusCode.Created, expCreate.status)
            val expStoryId = json.parseToJsonElement(expCreate.bodyAsText()).jsonObject["id"]!!.jsonPrimitive.content
            transaction {
                Stories.update({ Stories.id eq expStoryId }) {
                    it[expiresAt] = System.currentTimeMillis() - 5_000L
                }
            }
            assertEquals(
                HttpStatusCode.NotFound,
                client.get("/api/files/story-image/$expFilename") {
                    header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                }.status,
            )
            assertEquals(1, StoryRepository().purgeExpiredStories())
            assertFalse(FileStorageService.resolveFile("stories", expFilename)?.exists() == true)

            val quotaUser = client.register("Quota", "story_img_quota@example.com")
            try {
                val quotaFilenames = mutableListOf<String>()
                repeat(StoryRepository.MAX_UNCLAIMED_STORY_IMAGES_PER_USER) {
                    quotaFilenames += uploadImage(quotaUser.token)["filename"]!!.jsonPrimitive.content
                }
                val overQuota = client.post("/api/stories/images") {
                    header(HttpHeaders.Authorization, "Bearer ${quotaUser.token}")
                    contentType(ContentType.Application.Json)
                    setBody(buildJsonObject { put("base64Data", validBase64) }.toString())
                }
                assertEquals(HttpStatusCode.Conflict, overQuota.status, overQuota.bodyAsText())
                assertTrue(overQuota.bodyAsText().contains("STORY_IMAGE_QUOTA_EXCEEDED"))

                val freed = client.delete("/api/stories/images/${quotaFilenames.first()}") {
                    header(HttpHeaders.Authorization, "Bearer ${quotaUser.token}")
                }
                assertEquals(HttpStatusCode.NoContent, freed.status)
                assertFalse(FileStorageService.resolveFile("stories", quotaFilenames.first())?.exists() == true)
                quotaFilenames += uploadImage(quotaUser.token)["filename"]!!.jsonPrimitive.content
            } finally {
                FileStorageService.deleteStoryImagesForUser(quotaUser.id)
            }

            val rateUser = client.register("Rate", "story_img_rate@example.com")
            try {
                var sawRateLimited = false
                repeat(12) {
                    val resp = client.post("/api/stories/images") {
                        header(HttpHeaders.Authorization, "Bearer ${rateUser.token}")
                        contentType(ContentType.Application.Json)
                        setBody(buildJsonObject { put("base64Data", validBase64) }.toString())
                    }
                    if (resp.status == HttpStatusCode.Created) {
                        val uploadedName = json.parseToJsonElement(resp.bodyAsText()).jsonObject["filename"]!!.jsonPrimitive.content
                        FileStorageService.deleteStoryImage(uploadedName)
                    } else if (resp.status == HttpStatusCode.TooManyRequests && resp.bodyAsText().contains("RATE_LIMITED")) {
                        sawRateLimited = true
                    }
                }
                assertTrue(sawRateLimited)
            } finally {
                FileStorageService.deleteStoryImagesForUser(rateUser.id)
            }

            val acctUpload = uploadImage(alice.token)
            val acctFilename = acctUpload["filename"]!!.jsonPrimitive.content
            assertTrue(FileStorageService.resolveFile("stories", acctFilename)?.isFile == true)
            val deleteAccount = client.delete("/api/users/me") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                contentType(ContentType.Application.Json)
                setBody("""{"password":"password123"}""")
            }
            assertEquals(HttpStatusCode.OK, deleteAccount.status, deleteAccount.bodyAsText())
            assertFalse(FileStorageService.resolveFile("stories", acctFilename)?.exists() == true)
        } finally {
            FileStorageService.deleteStoryImagesForUser(alice.id)
            FileStorageService.deleteStoryImagesForUser(contact.id)
            FileStorageService.deleteStoryImagesForUser(closeFriend.id)
            FileStorageService.deleteStoryImagesForUser(stranger.id)
        }
    }

    @Test
    fun `supports viewer list, emoji reactions, withdraw, cross-device sync, block filtering, expiry purge, deletion, and rate limits`() = testApplication {
        application { moduleUnderTest() }
        val alice = client.register("Alice", "story_react_alice@example.com")
        val bob = client.register("Bob", "story_react_bob@example.com")
        val carol = client.register("Carol", "story_react_carol@example.com")
        val dave = client.register("Dave", "story_react_dave@example.com")
        addFriendship(alice.id, bob.id)
        addFriendship(alice.id, carol.id)

        val createResp = client.post("/api/stories") {
            header(HttpHeaders.Authorization, "Bearer ${alice.token}")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"secret-story-text","privacy":"CONTACTS","ttlHours":24}""")
        }
        assertEquals(HttpStatusCode.Created, createResp.status, createResp.bodyAsText())
        val storyId = json.parseToJsonElement(createResp.bodyAsText()).jsonObject["id"]!!.jsonPrimitive.content

        val nonAuthorViewers = client.get("/api/stories/$storyId/viewers") {
            header(HttpHeaders.Authorization, "Bearer ${bob.token}")
        }
        assertEquals(HttpStatusCode.Forbidden, nonAuthorViewers.status)
        assertTrue(nonAuthorViewers.bodyAsText().contains("STORY_FORBIDDEN"))

        val selfReact = client.put("/api/stories/$storyId/reaction") {
            header(HttpHeaders.Authorization, "Bearer ${alice.token}")
            contentType(ContentType.Application.Json)
            setBody("""{"emoji":"❤️"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, selfReact.status)
        assertTrue(selfReact.bodyAsText().contains("STORY_FORBIDDEN"))

        val invalidEmoji = client.put("/api/stories/$storyId/reaction") {
            header(HttpHeaders.Authorization, "Bearer ${bob.token}")
            contentType(ContentType.Application.Json)
            setBody("""{"emoji":"NOT_ALLOWED"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, invalidEmoji.status)
        assertTrue(invalidEmoji.bodyAsText().contains("STORY_INVALID_REACTION"))

        val strangerReact = client.put("/api/stories/$storyId/reaction") {
            header(HttpHeaders.Authorization, "Bearer ${dave.token}")
            contentType(ContentType.Application.Json)
            setBody("""{"emoji":"🔥"}""")
        }
        assertEquals(HttpStatusCode.NotFound, strangerReact.status)
        assertTrue(strangerReact.bodyAsText().contains("STORY_NOT_FOUND"))

        val bobView = client.post("/api/stories/$storyId/view") {
            header(HttpHeaders.Authorization, "Bearer ${bob.token}")
        }
        assertEquals(HttpStatusCode.OK, bobView.status)

        val wsClient = createClient { install(WebSockets) }
        wsClient.webSocket(
            request = {
                url("/ws")
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
            },
        ) {
            val bobReact = this@testApplication.client.put("/api/stories/$storyId/reaction") {
                header(HttpHeaders.Authorization, "Bearer ${bob.token}")
                contentType(ContentType.Application.Json)
                setBody("""{"emoji":"🔥"}""")
            }
            assertEquals(HttpStatusCode.OK, bobReact.status, bobReact.bodyAsText())
            assertEquals("🔥", json.parseToJsonElement(bobReact.bodyAsText()).jsonObject["myReaction"]!!.jsonPrimitive.content)

            val signal = withTimeout(10_000L) {
                while (true) {
                    val frame = incoming.receive()
                    if (frame !is Frame.Text) continue
                    val outer = json.decodeFromString<WsMessage>(frame.readText())
                    if (outer.type != "STORIES_CHANGED") continue
                    return@withTimeout json.parseToJsonElement(outer.payload).jsonObject
                }
                error("unreachable")
            }
            assertEquals(setOf("authorId"), signal.keys)
            assertEquals(alice.id, signal["authorId"]!!.jsonPrimitive.content)
            assertFalse(signal.toString().contains("🔥"))
            assertFalse(signal.toString().contains(bob.id))
            assertFalse(signal.toString().contains("secret-story-text"))
        }

        val carolReact = client.put("/api/stories/$storyId/reaction") {
            header(HttpHeaders.Authorization, "Bearer ${carol.token}")
            contentType(ContentType.Application.Json)
            setBody("""{"emoji":"❤️"}""")
        }
        assertEquals(HttpStatusCode.OK, carolReact.status, carolReact.bodyAsText())

        val bobChange = client.put("/api/stories/$storyId/reaction") {
            header(HttpHeaders.Authorization, "Bearer ${bob.token}")
            contentType(ContentType.Application.Json)
            setBody("""{"emoji":"❤️"}""")
        }
        assertEquals(HttpStatusCode.OK, bobChange.status)

        val bobFeed = client.getStoryFeed(bob.token).storyById(storyId)
        assertEquals("❤️", bobFeed["myReaction"]!!.jsonPrimitive.content)
        assertNull(bobFeed["reactionCount"])
        assertNull(bobFeed["viewCount"])

        val aliceFeed = client.getStoryFeed(alice.token).storyById(storyId)
        assertEquals(2, aliceFeed["viewCount"]!!.jsonPrimitive.int)
        assertEquals(2, aliceFeed["reactionCount"]!!.jsonPrimitive.int)
        assertNull(aliceFeed["myReaction"])

        val truncatedViewersResp = client.get("/api/stories/$storyId/viewers?limit=1") {
            header(HttpHeaders.Authorization, "Bearer ${alice.token}")
        }
        assertEquals(HttpStatusCode.OK, truncatedViewersResp.status, truncatedViewersResp.bodyAsText())
        val truncatedViewers = json.parseToJsonElement(truncatedViewersResp.bodyAsText()).jsonObject
        assertEquals(2, truncatedViewers["viewCount"]!!.jsonPrimitive.int)
        assertEquals(2, truncatedViewers["reactionCount"]!!.jsonPrimitive.int)
        assertEquals(true, truncatedViewers["hasMore"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(1, truncatedViewers["viewers"]!!.jsonArray.size)
        val summaryEntry = truncatedViewers["reactionCounts"]!!.jsonArray.single().jsonObject
        assertEquals("❤️", summaryEntry["emoji"]!!.jsonPrimitive.content)
        assertEquals(2, summaryEntry["count"]!!.jsonPrimitive.int)

        val bobWithdraw = client.delete("/api/stories/$storyId/reaction") {
            header(HttpHeaders.Authorization, "Bearer ${bob.token}")
        }
        assertEquals(HttpStatusCode.OK, bobWithdraw.status, bobWithdraw.bodyAsText())
        assertNull(json.parseToJsonElement(bobWithdraw.bodyAsText()).jsonObject["myReaction"])
        assertNull(client.getStoryFeed(bob.token).storyById(storyId)["myReaction"])
        val afterWithdraw = client.getStoryFeed(alice.token).storyById(storyId)
        assertEquals(2, afterWithdraw["viewCount"]!!.jsonPrimitive.int)
        assertEquals(1, afterWithdraw["reactionCount"]!!.jsonPrimitive.int)

        val blockResp = client.post("/api/users/block/${carol.id}") {
            header(HttpHeaders.Authorization, "Bearer ${alice.token}")
        }
        assertEquals(HttpStatusCode.OK, blockResp.status)
        val afterBlockFeed = client.getStoryFeed(alice.token).storyById(storyId)
        assertEquals(1, afterBlockFeed["viewCount"]!!.jsonPrimitive.int)
        assertEquals(0, afterBlockFeed["reactionCount"]!!.jsonPrimitive.int)
        val afterBlockViewers = json.parseToJsonElement(
            client.get("/api/stories/$storyId/viewers") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
            }.bodyAsText(),
        ).jsonObject
        assertEquals(listOf(bob.id), afterBlockViewers["viewers"]!!.jsonArray.map { it.jsonObject["userId"]!!.jsonPrimitive.content })
        assertEquals(
            HttpStatusCode.NotFound,
            client.put("/api/stories/$storyId/reaction") {
                header(HttpHeaders.Authorization, "Bearer ${carol.token}")
                contentType(ContentType.Application.Json)
                setBody("""{"emoji":"👍"}""")
            }.status,
        )
        assertEquals(
            HttpStatusCode.NotFound,
            client.delete("/api/stories/$storyId/reaction") {
                header(HttpHeaders.Authorization, "Bearer ${carol.token}")
            }.status,
        )

        val bobReactAgain = client.put("/api/stories/$storyId/reaction") {
            header(HttpHeaders.Authorization, "Bearer ${bob.token}")
            contentType(ContentType.Application.Json)
            setBody("""{"emoji":"👍"}""")
        }
        assertEquals(HttpStatusCode.OK, bobReactAgain.status)
        val deleteStoryResp = client.delete("/api/stories/$storyId") {
            header(HttpHeaders.Authorization, "Bearer ${alice.token}")
        }
        assertEquals(HttpStatusCode.OK, deleteStoryResp.status)
        transaction {
            assertTrue(StoryReactions.selectAll().where { StoryReactions.storyId eq storyId }.empty())
        }

        val expCreate = client.post("/api/stories") {
            header(HttpHeaders.Authorization, "Bearer ${alice.token}")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"expiring-react","privacy":"CONTACTS","ttlHours":24}""")
        }
        assertEquals(HttpStatusCode.Created, expCreate.status)
        val expStoryId = json.parseToJsonElement(expCreate.bodyAsText()).jsonObject["id"]!!.jsonPrimitive.content
        assertEquals(
            HttpStatusCode.OK,
            client.put("/api/stories/$expStoryId/reaction") {
                header(HttpHeaders.Authorization, "Bearer ${bob.token}")
                contentType(ContentType.Application.Json)
                setBody("""{"emoji":"😂"}""")
            }.status,
        )
        transaction {
            Stories.update({ Stories.id eq expStoryId }) {
                it[expiresAt] = System.currentTimeMillis() - 5_000L
            }
        }
        assertEquals(
            HttpStatusCode.NotFound,
            client.get("/api/stories/$expStoryId/viewers") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
            }.status,
        )
        assertEquals(
            HttpStatusCode.NotFound,
            client.put("/api/stories/$expStoryId/reaction") {
                header(HttpHeaders.Authorization, "Bearer ${bob.token}")
                contentType(ContentType.Application.Json)
                setBody("""{"emoji":"😮"}""")
            }.status,
        )
        assertEquals(1, StoryRepository().purgeExpiredStories())
        transaction {
            assertTrue(StoryReactions.selectAll().where { StoryReactions.storyId eq expStoryId }.empty())
        }

        val acctCreate = client.post("/api/stories") {
            header(HttpHeaders.Authorization, "Bearer ${alice.token}")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"acct-react","privacy":"CONTACTS","ttlHours":24}""")
        }
        assertEquals(HttpStatusCode.Created, acctCreate.status)
        val acctStoryId = json.parseToJsonElement(acctCreate.bodyAsText()).jsonObject["id"]!!.jsonPrimitive.content
        assertEquals(
            HttpStatusCode.OK,
            client.put("/api/stories/$acctStoryId/reaction") {
                header(HttpHeaders.Authorization, "Bearer ${bob.token}")
                contentType(ContentType.Application.Json)
                setBody("""{"emoji":"❤️"}""")
            }.status,
        )
        val bobOwnStory = client.post("/api/stories") {
            header(HttpHeaders.Authorization, "Bearer ${bob.token}")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"bob-own","privacy":"CONTACTS","ttlHours":24}""")
        }
        val bobStoryId = json.parseToJsonElement(bobOwnStory.bodyAsText()).jsonObject["id"]!!.jsonPrimitive.content
        assertEquals(
            HttpStatusCode.OK,
            client.put("/api/stories/$bobStoryId/reaction") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                contentType(ContentType.Application.Json)
                setBody("""{"emoji":"🔥"}""")
            }.status,
        )
        val deleteAlice = client.delete("/api/users/me") {
            header(HttpHeaders.Authorization, "Bearer ${alice.token}")
            contentType(ContentType.Application.Json)
            setBody("""{"password":"password123"}""")
        }
        assertEquals(HttpStatusCode.OK, deleteAlice.status, deleteAlice.bodyAsText())
        transaction {
            assertTrue(StoryReactions.selectAll().where { StoryReactions.storyId eq acctStoryId }.empty())
            assertTrue(StoryReactions.selectAll().where { StoryReactions.viewerId eq alice.id }.empty())
        }

        val rateStoryResp = client.post("/api/stories") {
            header(HttpHeaders.Authorization, "Bearer ${bob.token}")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"rate-target","privacy":"EVERYONE","ttlHours":24}""")
        }
        val rateStoryId = json.parseToJsonElement(rateStoryResp.bodyAsText()).jsonObject["id"]!!.jsonPrimitive.content
        var sawRateLimited = false
        repeat(65) {
            val resp = client.put("/api/stories/$rateStoryId/reaction") {
                header(HttpHeaders.Authorization, "Bearer ${dave.token}")
                contentType(ContentType.Application.Json)
                setBody("""{"emoji":"👍"}""")
            }
            if (resp.status == HttpStatusCode.TooManyRequests && resp.bodyAsText().contains("RATE_LIMITED")) {
                sawRateLimited = true
            }
        }
        assertTrue(sawRateLimited)
    }

    @Test
    fun `supports voice story upload, ownership, privacy, sync, quota, rate limit, purge, orphan gc, and account deletion`() = testApplication {
        application { moduleUnderTest() }
        val alice = client.register("Alice", "story_voice_alice@example.com")
        val contact = client.register("Bob", "story_voice_bob@example.com")
        val closeFriend = client.register("Carol", "story_voice_carol@example.com")
        val stranger = client.register("Dave", "story_voice_dave@example.com")
        addFriendship(alice.id, contact.id)
        addFriendship(alice.id, closeFriend.id)
        val validVoiceBase64 = sampleM4aBase64(durationMs = 6_500L)

        try {
            suspend fun uploadVoice(token: String, data: String = validVoiceBase64, durationMs: Long = 6_500L): JsonObject {
                val response = client.post("/api/stories/voices") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    contentType(ContentType.Application.Json)
                    setBody(
                        buildJsonObject {
                            put("base64Data", data)
                            put("durationMs", durationMs)
                        }.toString(),
                    )
                }
                assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
                return json.parseToJsonElement(response.bodyAsText()).jsonObject
            }

            val invalidPayloads = listOf(
                Base64.getEncoder().encodeToString("not-audio".toByteArray()) to 5_000L,
                sampleM4aBase64(durationMs = 5_000L, handlerType = "vide") to 5_000L,
                sampleM4aBase64(durationMs = 5_000L, includeSecondVideoTrack = true) to 5_000L,
                sampleM4aBase64(durationMs = 5_000L, majorBrand = "M4V ") to 5_000L,
                sampleM4aBase64(durationMs = 200L) to 200L,
                sampleM4aBase64(durationMs = 35_000L) to 35_000L,
            )
            for ((badData, badDuration) in invalidPayloads) {
                val badResp = client.post("/api/stories/voices") {
                    header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                    contentType(ContentType.Application.Json)
                    setBody(
                        buildJsonObject {
                            put("base64Data", badData)
                            put("durationMs", badDuration)
                        }.toString(),
                    )
                }
                assertEquals(HttpStatusCode.BadRequest, badResp.status, badResp.bodyAsText())
                assertTrue(badResp.bodyAsText().contains("STORY_INVALID_VOICE"))
            }

            val setCf = client.put("/api/stories/close-friends") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                contentType(ContentType.Application.Json)
                setBody("""{"friendIds":["${closeFriend.id}"]}""")
            }
            assertEquals(HttpStatusCode.OK, setCf.status)

            val uploaded = uploadVoice(alice.token)
            val voiceUrl = uploaded["voiceUrl"]!!.jsonPrimitive.content
            val filename = uploaded["filename"]!!.jsonPrimitive.content
            assertEquals(6_500L, uploaded["durationMs"]!!.jsonPrimitive.long)
            assertTrue(FileStorageService.resolveFile("stories", filename)?.isFile == true)

            val bobSteal = client.post("/api/stories") {
                header(HttpHeaders.Authorization, "Bearer ${contact.token}")
                contentType(ContentType.Application.Json)
                setBody(
                    buildJsonObject {
                        put("text", "")
                        put("voiceUrl", voiceUrl)
                        put("privacy", "EVERYONE")
                        put("ttlHours", 24)
                    }.toString(),
                )
            }
            assertEquals(HttpStatusCode.BadRequest, bobSteal.status)
            assertTrue(bobSteal.bodyAsText().contains("STORY_INVALID_VOICE"))

            val bobDelete = client.delete("/api/stories/voices/$filename") {
                header(HttpHeaders.Authorization, "Bearer ${contact.token}")
            }
            assertEquals(HttpStatusCode.BadRequest, bobDelete.status)
            assertTrue(FileStorageService.resolveFile("stories", filename)?.isFile == true)

            val imageUpload = client.post("/api/stories/images") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("base64Data", samplePngBase64(8, 8)) }.toString())
            }
            val imageUrl = json.parseToJsonElement(imageUpload.bodyAsText()).jsonObject["imageUrl"]!!.jsonPrimitive.content
            val imageFilename = json.parseToJsonElement(imageUpload.bodyAsText()).jsonObject["filename"]!!.jsonPrimitive.content
            val dualMedia = client.post("/api/stories") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                contentType(ContentType.Application.Json)
                setBody(
                    buildJsonObject {
                        put("text", "")
                        put("imageUrl", imageUrl)
                        put("voiceUrl", voiceUrl)
                        put("privacy", "EVERYONE")
                        put("ttlHours", 24)
                    }.toString(),
                )
            }
            assertEquals(HttpStatusCode.BadRequest, dualMedia.status)
            assertTrue(dualMedia.bodyAsText().contains("STORY_INVALID_VOICE"))
            FileStorageService.deleteStoryImage(imageFilename)

            val wsClient = createClient { install(WebSockets) }
            lateinit var storyId: String
            wsClient.webSocket(
                request = {
                    url("/ws")
                    header(HttpHeaders.Authorization, "Bearer ${closeFriend.token}")
                },
            ) {
                val createdResp = this@testApplication.client.post("/api/stories") {
                    header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                    contentType(ContentType.Application.Json)
                    setBody(
                        buildJsonObject {
                            put("text", "")
                            put("caption", "Morning memo")
                            put("voiceUrl", voiceUrl)
                            put("privacy", "CLOSE_FRIENDS")
                            put("ttlHours", 24)
                        }.toString(),
                    )
                }
                assertEquals(HttpStatusCode.Created, createdResp.status, createdResp.bodyAsText())
                val createdObj = json.parseToJsonElement(createdResp.bodyAsText()).jsonObject
                storyId = createdObj["id"]!!.jsonPrimitive.content
                assertEquals("VOICE", createdObj["mediaType"]!!.jsonPrimitive.content)
                assertEquals(voiceUrl, createdObj["voiceUrl"]!!.jsonPrimitive.content)
                assertEquals(6_500L, createdObj["mediaDurationMs"]!!.jsonPrimitive.long)

                val signal = withTimeout(10_000L) {
                    while (true) {
                        val frame = incoming.receive()
                        if (frame !is Frame.Text) continue
                        val outer = json.decodeFromString<WsMessage>(frame.readText())
                        if (outer.type != "STORIES_CHANGED") continue
                        return@withTimeout json.parseToJsonElement(outer.payload).jsonObject
                    }
                    error("unreachable")
                }
                assertEquals(setOf("authorId"), signal.keys)
                assertEquals(alice.id, signal["authorId"]!!.jsonPrimitive.content)
            }

            val reuseVoice = client.post("/api/stories") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                contentType(ContentType.Application.Json)
                setBody(
                    buildJsonObject {
                        put("text", "")
                        put("voiceUrl", voiceUrl)
                        put("privacy", "EVERYONE")
                        put("ttlHours", 24)
                    }.toString(),
                )
            }
            assertEquals(HttpStatusCode.Conflict, reuseVoice.status, reuseVoice.bodyAsText())
            assertTrue(reuseVoice.bodyAsText().contains("STORY_VOICE_CONFLICT"))

            val cfFeed = client.getStoryFeed(closeFriend.token).storyById(storyId)
            assertEquals("VOICE", cfFeed["mediaType"]!!.jsonPrimitive.content)
            assertEquals(voiceUrl, cfFeed["voiceUrl"]!!.jsonPrimitive.content)
            assertEquals(6_500L, cfFeed["mediaDurationMs"]!!.jsonPrimitive.long)
            assertTrue(storyId !in client.getStoryFeed(contact.token).storyIds())
            assertTrue(storyId !in client.getStoryFeed(stranger.token).storyIds())

            val cfFileResp = client.get("/api/files/story-voice/$filename") {
                header(HttpHeaders.Authorization, "Bearer ${closeFriend.token}")
            }
            assertEquals(HttpStatusCode.OK, cfFileResp.status)
            assertEquals("audio/mp4", cfFileResp.headers[HttpHeaders.ContentType]?.substringBefore(';'))
            assertEquals("private, no-store", cfFileResp.headers[HttpHeaders.CacheControl])
            assertEquals("nosniff", cfFileResp.headers["X-Content-Type-Options"])
            assertEquals("inline", cfFileResp.headers[HttpHeaders.ContentDisposition])
            assertTrue(cfFileResp.readBytes().isNotEmpty())

            assertEquals(
                HttpStatusCode.Forbidden,
                client.get("/api/files/story-voice/$filename") {
                    header(HttpHeaders.Authorization, "Bearer ${contact.token}")
                }.status,
            )
            assertEquals(
                HttpStatusCode.Forbidden,
                client.get("/api/files/story-voice/$filename") {
                    header(HttpHeaders.Authorization, "Bearer ${stranger.token}")
                }.status,
            )
            val badFileResp = client.get("/api/files/story-voice/bad!name.m4a") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
            }
            assertEquals(HttpStatusCode.BadRequest, badFileResp.status)
            assertTrue(badFileResp.bodyAsText().contains("STORY_INVALID_VOICE"))

            val claimedDelete = client.delete("/api/stories/voices/$filename") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
            }
            assertEquals(HttpStatusCode.NoContent, claimedDelete.status)
            assertTrue(FileStorageService.resolveFile("stories", filename)?.isFile == true)

            val deleteStoryResp = client.delete("/api/stories/$storyId") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
            }
            assertEquals(HttpStatusCode.OK, deleteStoryResp.status)
            assertTrue(FileStorageService.resolveFile("stories", filename)?.exists() != true)

            val expiredUpload = uploadVoice(alice.token)
            val expiredFilename = expiredUpload["filename"]!!.jsonPrimitive.content
            val expiredStoryResp = client.post("/api/stories") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                contentType(ContentType.Application.Json)
                setBody(
                    buildJsonObject {
                        put("text", "")
                        put("voiceUrl", expiredUpload["voiceUrl"]!!.jsonPrimitive.content)
                        put("privacy", "EVERYONE")
                        put("ttlHours", 6)
                    }.toString(),
                )
            }
            val expiredStoryId = json.parseToJsonElement(expiredStoryResp.bodyAsText()).jsonObject["id"]!!.jsonPrimitive.content
            transaction {
                Stories.update({ Stories.id eq expiredStoryId }) {
                    it[Stories.expiresAt] = System.currentTimeMillis() - 1_000L
                }
            }
            assertEquals(1, StoryRepository().purgeExpiredStories())
            assertTrue(FileStorageService.resolveFile("stories", expiredFilename)?.exists() != true)

            val staleUpload = uploadVoice(alice.token)
            val staleFilename = staleUpload["filename"]!!.jsonPrimitive.content
            val staleFile = FileStorageService.resolveFile("stories", staleFilename)!!
            assertTrue(staleFile.setLastModified(System.currentTimeMillis() - StoryRepository.STORY_IMAGE_ORPHAN_GRACE_MS - 10_000L))
            val keptUpload = uploadVoice(alice.token)
            val keptFilename = keptUpload["filename"]!!.jsonPrimitive.content
            val keptResp = client.post("/api/stories") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                contentType(ContentType.Application.Json)
                setBody(
                    buildJsonObject {
                        put("text", "")
                        put("voiceUrl", keptUpload["voiceUrl"]!!.jsonPrimitive.content)
                        put("privacy", "EVERYONE")
                        put("ttlHours", 24)
                    }.toString(),
                )
            }
            assertEquals(HttpStatusCode.Created, keptResp.status)
            val keptFile = FileStorageService.resolveFile("stories", keptFilename)!!
            assertTrue(keptFile.setLastModified(System.currentTimeMillis() - StoryRepository.STORY_IMAGE_ORPHAN_GRACE_MS - 10_000L))
            assertTrue(StoryRepository().deleteStaleUnreferencedVoices() >= 1)
            assertTrue(!staleFile.exists())
            assertTrue(keptFile.isFile)

            val quotaUser = client.register("Quota", "story_voice_quota@example.com")
            val quotaFiles = mutableListOf<String>()
            try {
                repeat(StoryRepository.MAX_UNCLAIMED_STORY_VOICES_PER_USER) {
                    quotaFiles += uploadVoice(quotaUser.token)["filename"]!!.jsonPrimitive.content
                }
                val overQuota = client.post("/api/stories/voices") {
                    header(HttpHeaders.Authorization, "Bearer ${quotaUser.token}")
                    contentType(ContentType.Application.Json)
                    setBody(
                        buildJsonObject {
                            put("base64Data", validVoiceBase64)
                            put("durationMs", 6_500L)
                        }.toString(),
                    )
                }
                assertEquals(HttpStatusCode.Conflict, overQuota.status, overQuota.bodyAsText())
                assertTrue(overQuota.bodyAsText().contains("STORY_VOICE_QUOTA_EXCEEDED"))

                val deleteOne = client.delete("/api/stories/voices/${quotaFiles.first()}") {
                    header(HttpHeaders.Authorization, "Bearer ${quotaUser.token}")
                }
                assertEquals(HttpStatusCode.NoContent, deleteOne.status)
                assertTrue(FileStorageService.resolveFile("stories", quotaFiles.first())?.exists() != true)
                quotaFiles += uploadVoice(quotaUser.token)["filename"]!!.jsonPrimitive.content
            } finally {
                FileStorageService.deleteStoryVoicesForUser(quotaUser.id)
            }

            val rateUser = client.register("Rate", "story_voice_rate@example.com")
            try {
                var sawRateLimited = false
                repeat(12) {
                    val resp = client.post("/api/stories/voices") {
                        header(HttpHeaders.Authorization, "Bearer ${rateUser.token}")
                        contentType(ContentType.Application.Json)
                        setBody(
                            buildJsonObject {
                                put("base64Data", validVoiceBase64)
                                put("durationMs", 6_500L)
                            }.toString(),
                        )
                    }
                    if (resp.status == HttpStatusCode.TooManyRequests && resp.bodyAsText().contains("RATE_LIMITED")) {
                        sawRateLimited = true
                    }
                }
                assertTrue(sawRateLimited)
            } finally {
                FileStorageService.deleteStoryVoicesForUser(rateUser.id)
            }

            val deleteAlice = client.delete("/api/users/me") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                contentType(ContentType.Application.Json)
                setBody("""{"password":"password123"}""")
            }
            assertEquals(HttpStatusCode.OK, deleteAlice.status, deleteAlice.bodyAsText())
            assertTrue(!keptFile.exists())
        } finally {
            FileStorageService.deleteStoryVoicesForUser(alice.id)
            FileStorageService.deleteStoryVoicesForUser(contact.id)
            FileStorageService.deleteStoryVoicesForUser(closeFriend.id)
            FileStorageService.deleteStoryVoicesForUser(stranger.id)
        }
    }

    @Test
    fun `supports video story upload, ownership, privacy, sync, quota, rate limit, purge, orphan gc, and account deletion`() = testApplication {
        application { moduleUnderTest() }
        val alice = client.register("Alice", "story_video_alice@example.com")
        val contact = client.register("Bob", "story_video_bob@example.com")
        val closeFriend = client.register("Carol", "story_video_carol@example.com")
        val stranger = client.register("Dave", "story_video_dave@example.com")
        addFriendship(alice.id, contact.id)
        addFriendship(alice.id, closeFriend.id)
        val validVideoBytes = sampleMp4VideoBytes(durationMs = 7_500L, width = 1280, height = 720, rotate90 = true)

        try {
            suspend fun uploadVideo(
                token: String,
                bytes: ByteArray = validVideoBytes,
                durationMs: Long = 7_500L,
            ): JsonObject {
                val response = client.post("/api/stories/videos?durationMs=$durationMs") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    contentType(ContentType.Video.MP4)
                    setBody(bytes)
                }
                assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
                return json.parseToJsonElement(response.bodyAsText()).jsonObject
            }

            val wrongContentType = client.post("/api/stories/videos") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                contentType(ContentType.Application.Json)
                setBody("""{"base64Data":"AAAA"}""")
            }
            assertEquals(HttpStatusCode.UnsupportedMediaType, wrongContentType.status, wrongContentType.bodyAsText())
            assertTrue(wrongContentType.bodyAsText().contains("STORY_INVALID_VIDEO"))

            val tooLarge = client.post("/api/stories/videos") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                contentType(ContentType.Video.MP4)
                setBody(ByteArray(StoryRepository.MAX_VIDEO_BYTES + 1))
            }
            assertEquals(413, tooLarge.status.value, tooLarge.bodyAsText())
            assertTrue(tooLarge.bodyAsText().contains("STORY_VIDEO_TOO_LARGE"))

            val invalidPayloads = listOf(
                "not-video".toByteArray() to 5_000L,
                sampleMp4VideoBytes(durationMs = 5_000L, width = 640, height = 480, handlerType = "soun") to 5_000L,
                sampleMp4VideoBytes(durationMs = 5_000L, width = 0, height = 480) to 5_000L,
                sampleMp4VideoBytes(durationMs = 5_000L, width = 640, height = 480, majorBrand = "M4A ") to 5_000L,
                sampleMp4VideoBytes(durationMs = 200L, width = 640, height = 480) to 200L,
                sampleMp4VideoBytes(durationMs = 35_000L, width = 640, height = 480) to 35_000L,
            )
            val invalidUser = client.register("Invalid", "story_video_invalid@example.com")
            for ((badBytes, badDuration) in invalidPayloads) {
                val badResp = client.post("/api/stories/videos?durationMs=$badDuration") {
                    header(HttpHeaders.Authorization, "Bearer ${invalidUser.token}")
                    contentType(ContentType.Video.MP4)
                    setBody(badBytes)
                }
                assertEquals(HttpStatusCode.BadRequest, badResp.status, badResp.bodyAsText())
                assertTrue(badResp.bodyAsText().contains("STORY_INVALID_VIDEO"))
            }

            val setCf = client.put("/api/stories/close-friends") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                contentType(ContentType.Application.Json)
                setBody("""{"friendIds":["${closeFriend.id}"]}""")
            }
            assertEquals(HttpStatusCode.OK, setCf.status)

            val uploaded = uploadVideo(alice.token)
            val videoUrl = uploaded["videoUrl"]!!.jsonPrimitive.content
            val filename = uploaded["filename"]!!.jsonPrimitive.content
            assertEquals(7_500L, uploaded["durationMs"]!!.jsonPrimitive.long)
            assertEquals(720, uploaded["width"]!!.jsonPrimitive.int)
            assertEquals(1280, uploaded["height"]!!.jsonPrimitive.int)
            assertTrue(FileStorageService.resolveFile("stories", filename)?.isFile == true)

            val bobSteal = client.post("/api/stories") {
                header(HttpHeaders.Authorization, "Bearer ${contact.token}")
                contentType(ContentType.Application.Json)
                setBody(
                    buildJsonObject {
                        put("text", "")
                        put("videoUrl", videoUrl)
                        put("privacy", "EVERYONE")
                        put("ttlHours", 24)
                    }.toString(),
                )
            }
            assertEquals(HttpStatusCode.BadRequest, bobSteal.status)
            assertTrue(bobSteal.bodyAsText().contains("STORY_INVALID_VIDEO"))

            val bobDelete = client.delete("/api/stories/videos/$filename") {
                header(HttpHeaders.Authorization, "Bearer ${contact.token}")
            }
            assertEquals(HttpStatusCode.BadRequest, bobDelete.status)
            assertTrue(FileStorageService.resolveFile("stories", filename)?.isFile == true)

            val imageUpload = client.post("/api/stories/images") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("base64Data", samplePngBase64(8, 8)) }.toString())
            }
            val imageObj = json.parseToJsonElement(imageUpload.bodyAsText()).jsonObject
            val dualMedia = client.post("/api/stories") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                contentType(ContentType.Application.Json)
                setBody(
                    buildJsonObject {
                        put("text", "")
                        put("imageUrl", imageObj["imageUrl"]!!.jsonPrimitive.content)
                        put("videoUrl", videoUrl)
                        put("privacy", "EVERYONE")
                        put("ttlHours", 24)
                    }.toString(),
                )
            }
            assertEquals(HttpStatusCode.BadRequest, dualMedia.status)
            assertTrue(dualMedia.bodyAsText().contains("STORY_INVALID_VIDEO"))
            FileStorageService.deleteStoryImage(imageObj["filename"]!!.jsonPrimitive.content)

            val wsClient = createClient { install(WebSockets) }
            lateinit var storyId: String
            wsClient.webSocket(
                request = {
                    url("/ws")
                    header(HttpHeaders.Authorization, "Bearer ${closeFriend.token}")
                },
            ) {
                val createdResp = this@testApplication.client.post("/api/stories") {
                    header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                    contentType(ContentType.Application.Json)
                    setBody(
                        buildJsonObject {
                            put("text", "")
                            put("caption", "Trip clip")
                            put("videoUrl", videoUrl)
                            put("privacy", "CLOSE_FRIENDS")
                            put("ttlHours", 24)
                        }.toString(),
                    )
                }
                assertEquals(HttpStatusCode.Created, createdResp.status, createdResp.bodyAsText())
                val createdObj = json.parseToJsonElement(createdResp.bodyAsText()).jsonObject
                storyId = createdObj["id"]!!.jsonPrimitive.content
                assertEquals("VIDEO", createdObj["mediaType"]!!.jsonPrimitive.content)
                assertEquals(videoUrl, createdObj["videoUrl"]!!.jsonPrimitive.content)
                assertEquals(720, createdObj["mediaWidth"]!!.jsonPrimitive.int)
                assertEquals(1280, createdObj["mediaHeight"]!!.jsonPrimitive.int)
                assertEquals(7_500L, createdObj["mediaDurationMs"]!!.jsonPrimitive.long)

                val signal = withTimeout(10_000L) {
                    while (true) {
                        val frame = incoming.receive()
                        if (frame !is Frame.Text) continue
                        val outer = json.decodeFromString<WsMessage>(frame.readText())
                        if (outer.type != "STORIES_CHANGED") continue
                        return@withTimeout json.parseToJsonElement(outer.payload).jsonObject
                    }
                    error("unreachable")
                }
                assertEquals(setOf("authorId"), signal.keys)
                assertEquals(alice.id, signal["authorId"]!!.jsonPrimitive.content)
            }

            val reuseVideo = client.post("/api/stories") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                contentType(ContentType.Application.Json)
                setBody(
                    buildJsonObject {
                        put("text", "")
                        put("videoUrl", videoUrl)
                        put("privacy", "EVERYONE")
                        put("ttlHours", 24)
                    }.toString(),
                )
            }
            assertEquals(HttpStatusCode.Conflict, reuseVideo.status, reuseVideo.bodyAsText())
            assertTrue(reuseVideo.bodyAsText().contains("STORY_VIDEO_CONFLICT"))

            val cfFeed = client.getStoryFeed(closeFriend.token).storyById(storyId)
            assertEquals("VIDEO", cfFeed["mediaType"]!!.jsonPrimitive.content)
            assertEquals(videoUrl, cfFeed["videoUrl"]!!.jsonPrimitive.content)
            assertEquals(720, cfFeed["mediaWidth"]!!.jsonPrimitive.int)
            assertEquals(1280, cfFeed["mediaHeight"]!!.jsonPrimitive.int)
            assertEquals(7_500L, cfFeed["mediaDurationMs"]!!.jsonPrimitive.long)
            assertTrue(storyId !in client.getStoryFeed(contact.token).storyIds())
            assertTrue(storyId !in client.getStoryFeed(stranger.token).storyIds())

            val cfFileResp = client.get("/api/files/story-video/$filename") {
                header(HttpHeaders.Authorization, "Bearer ${closeFriend.token}")
            }
            assertEquals(HttpStatusCode.OK, cfFileResp.status)
            assertEquals("video/mp4", cfFileResp.headers[HttpHeaders.ContentType]?.substringBefore(';'))
            assertEquals("private, no-store", cfFileResp.headers[HttpHeaders.CacheControl])
            assertEquals("nosniff", cfFileResp.headers["X-Content-Type-Options"])
            assertEquals("inline", cfFileResp.headers[HttpHeaders.ContentDisposition])
            assertTrue(cfFileResp.readBytes().isNotEmpty())

            assertEquals(
                HttpStatusCode.Forbidden,
                client.get("/api/files/story-video/$filename") {
                    header(HttpHeaders.Authorization, "Bearer ${contact.token}")
                }.status,
            )
            assertEquals(
                HttpStatusCode.Forbidden,
                client.get("/api/files/story-video/$filename") {
                    header(HttpHeaders.Authorization, "Bearer ${stranger.token}")
                }.status,
            )
            val badFileResp = client.get("/api/files/story-video/bad!name.mp4") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
            }
            assertEquals(HttpStatusCode.BadRequest, badFileResp.status)
            assertTrue(badFileResp.bodyAsText().contains("STORY_INVALID_VIDEO"))

            val claimedDelete = client.delete("/api/stories/videos/$filename") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
            }
            assertEquals(HttpStatusCode.NoContent, claimedDelete.status)
            assertTrue(FileStorageService.resolveFile("stories", filename)?.isFile == true)

            val deleteStoryResp = client.delete("/api/stories/$storyId") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
            }
            assertEquals(HttpStatusCode.OK, deleteStoryResp.status)
            assertTrue(FileStorageService.resolveFile("stories", filename)?.exists() != true)

            val expiredUpload = uploadVideo(alice.token)
            val expiredFilename = expiredUpload["filename"]!!.jsonPrimitive.content
            val expiredStoryResp = client.post("/api/stories") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                contentType(ContentType.Application.Json)
                setBody(
                    buildJsonObject {
                        put("text", "")
                        put("videoUrl", expiredUpload["videoUrl"]!!.jsonPrimitive.content)
                        put("privacy", "EVERYONE")
                        put("ttlHours", 6)
                    }.toString(),
                )
            }
            val expiredStoryId = json.parseToJsonElement(expiredStoryResp.bodyAsText()).jsonObject["id"]!!.jsonPrimitive.content
            transaction {
                Stories.update({ Stories.id eq expiredStoryId }) {
                    it[Stories.expiresAt] = System.currentTimeMillis() - 1_000L
                }
            }
            assertEquals(1, StoryRepository().purgeExpiredStories())
            assertTrue(FileStorageService.resolveFile("stories", expiredFilename)?.exists() != true)

            val staleUpload = uploadVideo(alice.token)
            val staleFilename = staleUpload["filename"]!!.jsonPrimitive.content
            val staleFile = FileStorageService.resolveFile("stories", staleFilename)!!
            assertTrue(staleFile.setLastModified(System.currentTimeMillis() - StoryRepository.STORY_IMAGE_ORPHAN_GRACE_MS - 10_000L))
            val keptUpload = uploadVideo(alice.token)
            val keptFilename = keptUpload["filename"]!!.jsonPrimitive.content
            val keptResp = client.post("/api/stories") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                contentType(ContentType.Application.Json)
                setBody(
                    buildJsonObject {
                        put("text", "")
                        put("videoUrl", keptUpload["videoUrl"]!!.jsonPrimitive.content)
                        put("privacy", "EVERYONE")
                        put("ttlHours", 24)
                    }.toString(),
                )
            }
            assertEquals(HttpStatusCode.Created, keptResp.status)
            val keptFile = FileStorageService.resolveFile("stories", keptFilename)!!
            assertTrue(keptFile.setLastModified(System.currentTimeMillis() - StoryRepository.STORY_IMAGE_ORPHAN_GRACE_MS - 10_000L))
            assertTrue(StoryRepository().deleteStaleUnreferencedVideos() >= 1)
            assertTrue(!staleFile.exists())
            assertTrue(keptFile.isFile)

            val quotaUser = client.register("Quota", "story_video_quota@example.com")
            val quotaFiles = mutableListOf<String>()
            try {
                repeat(StoryRepository.MAX_UNCLAIMED_STORY_VIDEOS_PER_USER) {
                    quotaFiles += uploadVideo(quotaUser.token)["filename"]!!.jsonPrimitive.content
                }
                val overQuota = client.post("/api/stories/videos?durationMs=7500") {
                    header(HttpHeaders.Authorization, "Bearer ${quotaUser.token}")
                    contentType(ContentType.Video.MP4)
                    setBody(validVideoBytes)
                }
                assertEquals(HttpStatusCode.Conflict, overQuota.status, overQuota.bodyAsText())
                assertTrue(overQuota.bodyAsText().contains("STORY_VIDEO_QUOTA_EXCEEDED"))

                val deleteOne = client.delete("/api/stories/videos/${quotaFiles.first()}") {
                    header(HttpHeaders.Authorization, "Bearer ${quotaUser.token}")
                }
                assertEquals(HttpStatusCode.NoContent, deleteOne.status)
                assertTrue(FileStorageService.resolveFile("stories", quotaFiles.first())?.exists() != true)
                quotaFiles += uploadVideo(quotaUser.token)["filename"]!!.jsonPrimitive.content
            } finally {
                FileStorageService.deleteStoryVideosForUser(quotaUser.id)
            }

            val rateUser = client.register("Rate", "story_video_rate@example.com")
            try {
                var sawRateLimited = false
                repeat(8) {
                    val resp = client.post("/api/stories/videos?durationMs=7500") {
                        header(HttpHeaders.Authorization, "Bearer ${rateUser.token}")
                        contentType(ContentType.Video.MP4)
                        setBody(validVideoBytes)
                    }
                    if (resp.status == HttpStatusCode.TooManyRequests && resp.bodyAsText().contains("RATE_LIMITED")) {
                        sawRateLimited = true
                    }
                }
                assertTrue(sawRateLimited)
            } finally {
                FileStorageService.deleteStoryVideosForUser(rateUser.id)
            }

            val deleteAlice = client.delete("/api/users/me") {
                header(HttpHeaders.Authorization, "Bearer ${alice.token}")
                contentType(ContentType.Application.Json)
                setBody("""{"password":"password123"}""")
            }
            assertEquals(HttpStatusCode.OK, deleteAlice.status, deleteAlice.bodyAsText())
            assertTrue(!keptFile.exists())
        } finally {
            FileStorageService.deleteStoryVideosForUser(alice.id)
            FileStorageService.deleteStoryVideosForUser(contact.id)
            FileStorageService.deleteStoryVideosForUser(closeFriend.id)
            FileStorageService.deleteStoryVideosForUser(stranger.id)
        }
    }

    private fun sampleMp4VideoBytes(
        durationMs: Long,
        width: Int,
        height: Int,
        handlerType: String = "vide",
        majorBrand: String = "mp42",
        rotate90: Boolean = false,
    ): ByteArray {
        fun box(type: String, payload: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            DataOutputStream(out).use { dos ->
                dos.writeInt(8 + payload.size)
                dos.write(type.toByteArray(Charsets.ISO_8859_1))
                dos.write(payload)
            }
            return out.toByteArray()
        }
        val ftypPayload = ByteArrayOutputStream()
        DataOutputStream(ftypPayload).use { dos ->
            dos.write(majorBrand.toByteArray(Charsets.ISO_8859_1))
            dos.writeInt(0)
            dos.write(majorBrand.toByteArray(Charsets.ISO_8859_1))
        }
        val mvhdPayload = ByteArrayOutputStream()
        DataOutputStream(mvhdPayload).use { dos ->
            dos.writeInt(0)
            dos.writeInt(0)
            dos.writeInt(0)
            dos.writeInt(1_000)
            dos.writeInt(durationMs.toInt())
        }
        val tkhdPayload = ByteArrayOutputStream()
        DataOutputStream(tkhdPayload).use { dos ->
            dos.writeInt(0)
            dos.writeInt(0)
            dos.writeInt(0)
            dos.writeInt(1)
            dos.writeInt(0)
            dos.writeInt(durationMs.toInt())
            dos.write(ByteArray(8))
            dos.writeShort(0)
            dos.writeShort(0)
            dos.writeShort(0)
            dos.writeShort(0)
            if (rotate90) {
                dos.writeInt(0)
                dos.writeInt(0x00010000)
                dos.writeInt(0)
                dos.writeInt(-0x00010000)
                dos.writeInt(0)
                dos.writeInt(0)
                dos.writeInt(0)
                dos.writeInt(0)
                dos.writeInt(0x40000000)
            } else {
                dos.writeInt(0x00010000)
                dos.writeInt(0)
                dos.writeInt(0)
                dos.writeInt(0)
                dos.writeInt(0x00010000)
                dos.writeInt(0)
                dos.writeInt(0)
                dos.writeInt(0)
                dos.writeInt(0x40000000)
            }
            dos.writeInt(width shl 16)
            dos.writeInt(height shl 16)
        }
        val hdlrPayload = ByteArrayOutputStream()
        DataOutputStream(hdlrPayload).use { dos ->
            dos.writeInt(0)
            dos.writeInt(0)
            dos.write(handlerType.toByteArray(Charsets.ISO_8859_1))
            dos.write(ByteArray(12))
            dos.writeByte(0)
        }
        val trakPayload = ByteArrayOutputStream()
        trakPayload.write(box("tkhd", tkhdPayload.toByteArray()))
        trakPayload.write(box("mdia", box("hdlr", hdlrPayload.toByteArray())))
        val moovPayload = ByteArrayOutputStream()
        moovPayload.write(box("mvhd", mvhdPayload.toByteArray()))
        moovPayload.write(box("trak", trakPayload.toByteArray()))
        val out = ByteArrayOutputStream()
        out.write(box("ftyp", ftypPayload.toByteArray()))
        out.write(box("mdat", byteArrayOf(0, 1, 2, 3, 4, 5)))
        out.write(box("moov", moovPayload.toByteArray()))
        return out.toByteArray()
    }

    private fun sampleM4aBase64(
        durationMs: Long,
        handlerType: String = "soun",
        majorBrand: String = "M4A ",
        includeSecondVideoTrack: Boolean = false,
    ): String {
        fun box(type: String, payload: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            DataOutputStream(out).use { dos ->
                dos.writeInt(8 + payload.size)
                dos.write(type.toByteArray(Charsets.ISO_8859_1))
                dos.write(payload)
            }
            return out.toByteArray()
        }
        fun trackBox(handler: String): ByteArray {
            val hdlrPayload = ByteArrayOutputStream()
            DataOutputStream(hdlrPayload).use { dos ->
                dos.writeInt(0)
                dos.writeInt(0)
                dos.write(handler.toByteArray(Charsets.ISO_8859_1))
                dos.write(ByteArray(12))
                dos.writeByte(0)
            }
            val mdia = box("mdia", box("hdlr", hdlrPayload.toByteArray()))
            return box("trak", mdia)
        }
        val ftypPayload = ByteArrayOutputStream()
        DataOutputStream(ftypPayload).use { dos ->
            dos.write(majorBrand.toByteArray(Charsets.ISO_8859_1))
            dos.writeInt(0)
            dos.write(majorBrand.toByteArray(Charsets.ISO_8859_1))
        }
        val mvhdPayload = ByteArrayOutputStream()
        DataOutputStream(mvhdPayload).use { dos ->
            dos.writeInt(0)
            dos.writeInt(0)
            dos.writeInt(0)
            dos.writeInt(1_000)
            dos.writeInt(durationMs.toInt())
        }
        val moovPayload = ByteArrayOutputStream()
        moovPayload.write(box("mvhd", mvhdPayload.toByteArray()))
        moovPayload.write(trackBox(handlerType))
        if (includeSecondVideoTrack) {
            moovPayload.write(trackBox("vide"))
        }
        val mdat = box("mdat", byteArrayOf(0, 1, 2, 3))
        val fileBytes = ByteArrayOutputStream()
        fileBytes.write(box("ftyp", ftypPayload.toByteArray()))
        fileBytes.write(box("moov", moovPayload.toByteArray()))
        fileBytes.write(mdat)
        return Base64.getEncoder().encodeToString(fileBytes.toByteArray())
    }

    private fun samplePngBase64(width: Int, height: Int): String {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        try {
            graphics.color = Color(0x1E, 0x88, 0xE5)
            graphics.fillRect(0, 0, width, height)
        } finally {
            graphics.dispose()
        }
        val output = ByteArrayOutputStream()
        assertTrue(ImageIO.write(image, "png", output))
        image.flush()
        return Base64.getEncoder().encodeToString(output.toByteArray())
    }

    private companion object {
        val counter = AtomicInteger()
    }
}
