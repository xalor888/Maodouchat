package com.maodouchat.server

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.Friendships
import com.maodouchat.server.db.ModerationAuditLog
import com.maodouchat.server.db.Reports
import com.maodouchat.server.db.Stories
import com.maodouchat.server.db.StoryReactions
import com.maodouchat.server.db.StoryViews
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.model.WsMessage
import com.maodouchat.server.plugins.ConnectionRegistry
import com.maodouchat.server.plugins.configureAdminAssets
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureRouting
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureSockets
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.SignalingRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.service.CallInviteRateLimiter
import com.maodouchat.server.service.FileStorageService
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.resolveFile
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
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
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class StoryGovernanceRouteTest {

    private val json = Json { ignoreUnknownKeys = true }

    private data class RegisteredUser(val id: String, val token: String)

    private fun Application.moduleUnderTest() {
        System.setProperty(
            "DATABASE_URL",
            "jdbc:h2:mem:story-gov-${counter.incrementAndGet()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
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

    private suspend fun HttpClient.adminSession(userToken: String): String {
        val response = post("/api/admin/session") {
            header(HttpHeaders.Authorization, "Bearer $userToken")
            contentType(ContentType.Application.Json)
            setBody("""{"password":"password123"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        return (json.parseToJsonElement(response.bodyAsText()) as JsonObject)["token"]!!.jsonPrimitive.content
    }

    private suspend fun HttpClient.createStory(
        token: String,
        text: String,
        privacy: String = "EVERYONE",
        imageUrl: String? = null,
    ): JsonObject {
        val imageField = if (imageUrl != null) ""","imageUrl":"$imageUrl"""" else ""
        val response = post("/api/stories") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"$text","privacy":"$privacy","ttlHours":24$imageField}""")
        }
        assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
        return json.parseToJsonElement(response.bodyAsText()).jsonObject
    }

    private suspend fun HttpClient.submitStoryReport(
        token: String,
        storyId: String,
        reason: String = "垃圾信息",
        description: String? = null,
    ) = post("/api/reports") {
        header(HttpHeaders.Authorization, "Bearer $token")
        contentType(ContentType.Application.Json)
        val descField = if (description != null) ""","description":"$description"""" else ""
        setBody("""{"targetType":"STORY","targetId":"$storyId","reason":"$reason"$descField}""")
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

    private fun samplePngBase64(): String {
        val image = BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        try {
            graphics.color = Color(0x1E, 0x88, 0xE5)
            graphics.fillRect(0, 0, 16, 16)
        } finally {
            graphics.dispose()
        }
        val output = ByteArrayOutputStream()
        assertTrue(ImageIO.write(image, "png", output))
        image.flush()
        return Base64.getEncoder().encodeToString(output.toByteArray())
    }

    @Test
    fun `story reports enforce visibility, self, block, expiry, deleted author, dedup, and feature flag`() = testApplication {
        application { moduleUnderTest() }
        val author = client.register("Author", "sg_author@example.com")
        val contact = client.register("Contact", "sg_contact@example.com")
        val closeFriend = client.register("CloseFriend", "sg_cf@example.com")
        val stranger = client.register("Stranger", "sg_stranger@example.com")
        val blockedViewer = client.register("Blocked", "sg_blocked@example.com")
        val deletedAuthor = client.register("DeletedAuthor", "sg_deleted@example.com")

        addFriendship(author.id, contact.id)
        val cfResp = client.put("/api/stories/close-friends") {
            header(HttpHeaders.Authorization, "Bearer ${author.token}")
            contentType(ContentType.Application.Json)
            setBody("""{"friendIds":["${closeFriend.id}"]}""")
        }
        assertEquals(HttpStatusCode.OK, cfResp.status, cfResp.bodyAsText())

        val blockResp = client.post("/api/users/block/${blockedViewer.id}") {
            header(HttpHeaders.Authorization, "Bearer ${author.token}")
        }
        assertEquals(HttpStatusCode.OK, blockResp.status, blockResp.bodyAsText())

        val publicStoryId = client.createStory(author.token, "Public story", "EVERYONE")["id"]!!.jsonPrimitive.content
        val contactsStoryId = client.createStory(author.token, "Contacts story", "CONTACTS")["id"]!!.jsonPrimitive.content
        val closeStoryId = client.createStory(author.token, "Close story", "CLOSE_FRIENDS")["id"]!!.jsonPrimitive.content
        val onlyMeStoryId = client.createStory(author.token, "Private story", "ONLY_ME")["id"]!!.jsonPrimitive.content
        val expiredStoryId = client.createStory(author.token, "Expired story", "EVERYONE")["id"]!!.jsonPrimitive.content
        val deletedAuthorStoryId = client.createStory(deletedAuthor.token, "Deleted author story", "EVERYONE")["id"]!!.jsonPrimitive.content

        transaction {
            Stories.update({ Stories.id eq expiredStoryId }) {
                it[Stories.expiresAt] = System.currentTimeMillis() - 1_000L
            }
            Users.update({ Users.id eq deletedAuthor.id }) {
                it[Users.deletedAt] = System.currentTimeMillis()
            }
        }

        assertEquals(HttpStatusCode.BadRequest, client.submitStoryReport(author.token, publicStoryId).status)
        assertEquals(HttpStatusCode.BadRequest, client.submitStoryReport(blockedViewer.token, publicStoryId).status)
        assertEquals(HttpStatusCode.BadRequest, client.submitStoryReport(stranger.token, contactsStoryId).status)
        assertEquals(HttpStatusCode.BadRequest, client.submitStoryReport(stranger.token, closeStoryId).status)
        assertEquals(HttpStatusCode.BadRequest, client.submitStoryReport(stranger.token, onlyMeStoryId).status)
        assertEquals(HttpStatusCode.BadRequest, client.submitStoryReport(stranger.token, expiredStoryId).status)
        assertEquals(HttpStatusCode.BadRequest, client.submitStoryReport(stranger.token, deletedAuthorStoryId).status)
        assertEquals(HttpStatusCode.BadRequest, client.submitStoryReport(contact.token, "missing-story").status)

        val firstReport = client.submitStoryReport(contact.token, contactsStoryId, "骚扰", "bad content")
        assertEquals(HttpStatusCode.Created, firstReport.status, firstReport.bodyAsText())
        val firstReportJson = json.parseToJsonElement(firstReport.bodyAsText()).jsonObject
        val firstReportId = firstReportJson["id"]!!.jsonPrimitive.content
        assertEquals("STORY", firstReportJson["targetType"]!!.jsonPrimitive.content)
        assertEquals(contactsStoryId, firstReportJson["targetId"]!!.jsonPrimitive.content)
        assertEquals("OPEN", firstReportJson["status"]!!.jsonPrimitive.content)

        val duplicateReport = client.submitStoryReport(contact.token, contactsStoryId, "垃圾信息")
        assertEquals(HttpStatusCode.Created, duplicateReport.status, duplicateReport.bodyAsText())
        assertEquals(firstReportId, json.parseToJsonElement(duplicateReport.bodyAsText()).jsonObject["id"]!!.jsonPrimitive.content)

        val cfReport = client.submitStoryReport(closeFriend.token, closeStoryId, "不当内容")
        assertEquals(HttpStatusCode.Created, cfReport.status, cfReport.bodyAsText())

        val secondReporterOnPublic = client.submitStoryReport(closeFriend.token, publicStoryId, "垃圾信息")
        assertEquals(HttpStatusCode.Created, secondReporterOnPublic.status, secondReporterOnPublic.bodyAsText())
        val firstReporterOnPublic = client.submitStoryReport(contact.token, publicStoryId, "垃圾信息")
        assertEquals(HttpStatusCode.Created, firstReporterOnPublic.status, firstReporterOnPublic.bodyAsText())
        assertTrue(
            json.parseToJsonElement(secondReporterOnPublic.bodyAsText()).jsonObject["id"]!!.jsonPrimitive.content !=
                json.parseToJsonElement(firstReporterOnPublic.bodyAsText()).jsonObject["id"]!!.jsonPrimitive.content,
        )

        val downgrade = client.put("/api/stories/$publicStoryId/privacy") {
            header(HttpHeaders.Authorization, "Bearer ${author.token}")
            contentType(ContentType.Application.Json)
            setBody("""{"privacy":"ONLY_ME"}""")
        }
        assertEquals(HttpStatusCode.OK, downgrade.status, downgrade.bodyAsText())
        val freshViewer = client.register("Fresh", "sg_fresh@example.com")
        assertEquals(HttpStatusCode.BadRequest, client.submitStoryReport(freshViewer.token, publicStoryId).status)

        val previousAdmins = System.getProperty("MASTER_ADMINS")
        System.setProperty("MASTER_ADMINS", author.id)
        try {
            assertTrue(RuntimeConfigService.set(RuntimeConfigService.KEY_BLOCK_REPORT_ENABLED, "false", author.id))
            val disabled = client.submitStoryReport(freshViewer.token, closeStoryId)
            assertEquals(HttpStatusCode.Forbidden, disabled.status, disabled.bodyAsText())
            assertTrue(disabled.bodyAsText().contains("block_report_disabled"))
        } finally {
            RuntimeConfigService.set(RuntimeConfigService.KEY_BLOCK_REPORT_ENABLED, "true", author.id)
            if (previousAdmins == null) {
                System.clearProperty("MASTER_ADMINS")
            } else {
                System.setProperty("MASTER_ADMINS", previousAdmins)
            }
        }
    }

    @Test
    fun `moderator deletes story with media cleanup, broadcast, audit, alreadyGone handling, and author restriction`() = testApplication {
        application { moduleUnderTest() }
        val author = client.register("Author", "sg_mod_author@example.com")
        val viewer = client.register("Viewer", "sg_mod_viewer@example.com")
        val reporter2 = client.register("Reporter2", "sg_mod_rep2@example.com")
        val moderator = client.register("Moderator", "sg_mod_user@example.com")
        transaction {
            Users.update({ Users.id eq moderator.id }) { it[Users.isModerator] = true }
        }

        val uploadResp = client.post("/api/stories/images") {
            header(HttpHeaders.Authorization, "Bearer ${author.token}")
            contentType(ContentType.Application.Json)
            setBody("""{"base64Data":"${samplePngBase64()}"}""")
        }
        assertEquals(HttpStatusCode.Created, uploadResp.status, uploadResp.bodyAsText())
        val uploaded = json.parseToJsonElement(uploadResp.bodyAsText()).jsonObject
        val imageUrl = uploaded["imageUrl"]!!.jsonPrimitive.content
        val imageFilename = uploaded["filename"]!!.jsonPrimitive.content
        val imageFile = FileStorageService.resolveFile("stories", imageFilename)
        assertNotNull(imageFile)
        assertTrue(imageFile.isFile)

        val story = client.createStory(author.token, "Secret moderation text", "EVERYONE", imageUrl = imageUrl)
        val storyId = story["id"]!!.jsonPrimitive.content

        assertEquals(
            HttpStatusCode.OK,
            client.post("/api/stories/$storyId/view") {
                header(HttpHeaders.Authorization, "Bearer ${viewer.token}")
            }.status,
        )
        assertEquals(
            HttpStatusCode.OK,
            client.put("/api/stories/$storyId/reaction") {
                header(HttpHeaders.Authorization, "Bearer ${viewer.token}")
                contentType(ContentType.Application.Json)
                setBody("""{"emoji":"🔥"}""")
            }.status,
        )

        val rep1Resp = client.submitStoryReport(viewer.token, storyId, "违法内容")
        assertEquals(HttpStatusCode.Created, rep1Resp.status, rep1Resp.bodyAsText())
        val rep1Id = json.parseToJsonElement(rep1Resp.bodyAsText()).jsonObject["id"]!!.jsonPrimitive.content
        val rep2Resp = client.submitStoryReport(reporter2.token, storyId, "垃圾信息")
        assertEquals(HttpStatusCode.Created, rep2Resp.status, rep2Resp.bodyAsText())
        val rep2Id = json.parseToJsonElement(rep2Resp.bodyAsText()).jsonObject["id"]!!.jsonPrimitive.content

        val secondStoryId = client.createStory(author.token, "Second story", "EVERYONE")["id"]!!.jsonPrimitive.content
        val restrictRepResp = client.submitStoryReport(viewer.token, secondStoryId, "骚扰")
        assertEquals(HttpStatusCode.Created, restrictRepResp.status, restrictRepResp.bodyAsText())
        val restrictRepId = json.parseToJsonElement(restrictRepResp.bodyAsText()).jsonObject["id"]!!.jsonPrimitive.content

        val modStoryId = client.createStory(moderator.token, "Moderator story", "EVERYONE")["id"]!!.jsonPrimitive.content
        val selfModRepId = json.parseToJsonElement(
            client.submitStoryReport(viewer.token, modStoryId, "垃圾信息").bodyAsText(),
        ).jsonObject["id"]!!.jsonPrimitive.content

        val protectedAction = client.post("/api/moderator/reports/$selfModRepId/action") {
            header(HttpHeaders.Authorization, "Bearer ${moderator.token}")
            contentType(ContentType.Application.Json)
            setBody("""{"action":"RESTRICT_POSTS_7D"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, protectedAction.status, protectedAction.bodyAsText())

        val wsClient = createClient { install(WebSockets) }
        var authorGotHint = false
        var viewerGotHint = false
        var leakedPlaintext = false
        try {
            coroutineScope {
                val authorWs = async {
                    wsClient.webSocket({
                        url("/ws")
                        header(HttpHeaders.Authorization, "Bearer ${author.token}")
                    }) {
                        for (frame in incoming) {
                            if (frame !is Frame.Text) continue
                            val text = frame.readText()
                            if (text.contains("Secret moderation text")) leakedPlaintext = true
                            val outer = runCatching { json.decodeFromString<WsMessage>(text) }.getOrNull() ?: continue
                            if (outer.type == "STORIES_CHANGED") {
                                val payloadAuthor = json.parseToJsonElement(outer.payload).jsonObject["authorId"]?.jsonPrimitive?.content
                                if (payloadAuthor == author.id) authorGotHint = true
                            }
                        }
                    }
                }
                val viewerWs = async {
                    wsClient.webSocket({
                        url("/ws")
                        header(HttpHeaders.Authorization, "Bearer ${viewer.token}")
                    }) {
                        for (frame in incoming) {
                            if (frame !is Frame.Text) continue
                            val text = frame.readText()
                            if (text.contains("Secret moderation text")) leakedPlaintext = true
                            val outer = runCatching { json.decodeFromString<WsMessage>(text) }.getOrNull() ?: continue
                            if (outer.type == "STORIES_CHANGED") {
                                val payloadAuthor = json.parseToJsonElement(outer.payload).jsonObject["authorId"]?.jsonPrimitive?.content
                                if (payloadAuthor == author.id) viewerGotHint = true
                            }
                        }
                    }
                }
                try {
                    withTimeoutOrNull(10_000L) {
                        while (ConnectionRegistry.onlineUsers[author.id].isNullOrEmpty() || ConnectionRegistry.onlineUsers[viewer.id].isNullOrEmpty()) {
                            delay(20)
                        }
                        true
                    } ?: error("WebSocket 未在 10s 内注册")

                    val deleteResp = client.post("/api/moderator/reports/$rep1Id/action") {
                        header(HttpHeaders.Authorization, "Bearer ${moderator.token}")
                        contentType(ContentType.Application.Json)
                        setBody("""{"action":"DELETE_CONTENT","resolutionNote":"违规清除"}""")
                    }
                    assertEquals(HttpStatusCode.OK, deleteResp.status, deleteResp.bodyAsText())
                    val resolved = json.parseToJsonElement(deleteResp.bodyAsText()).jsonObject
                    assertEquals("RESOLVED", resolved["status"]!!.jsonPrimitive.content)
                    assertEquals("DELETE_CONTENT", resolved["actionTaken"]!!.jsonPrimitive.content)

                    withTimeoutOrNull(10_000L) {
                        while (!authorGotHint || !viewerGotHint) delay(20)
                    }
                    assertTrue(authorGotHint, "Author should receive STORIES_CHANGED")
                    assertTrue(viewerGotHint, "Viewer should receive STORIES_CHANGED")
                    assertFalse(leakedPlaintext, "WS hint must not leak story text")
                } finally {
                    authorWs.cancel()
                    viewerWs.cancel()
                }
            }
        } finally {
            wsClient.close()
        }

        transaction {
            assertEquals(0L, Stories.selectAll().where { Stories.id eq storyId }.count())
            assertEquals(0L, StoryViews.selectAll().where { StoryViews.storyId eq storyId }.count())
            assertEquals(0L, StoryReactions.selectAll().where { StoryReactions.storyId eq storyId }.count())
            val auditDetail = ModerationAuditLog.selectAll()
                .where { ModerationAuditLog.action eq "REPORT_ACTION_APPLIED" }
                .mapNotNull { it[ModerationAuditLog.detail] }
                .single { it.contains("reportId=$rep1Id") }
            assertTrue(auditDetail.contains("targetType=STORY"), auditDetail)
            assertTrue(auditDetail.contains("targetId=$storyId"), auditDetail)
        }
        assertFalse(imageFile.exists(), "Deleted story image must be removed from disk")

        val alreadyGoneResp = client.post("/api/moderator/reports/$rep2Id/action") {
            header(HttpHeaders.Authorization, "Bearer ${moderator.token}")
            contentType(ContentType.Application.Json)
            setBody("""{"action":"DELETE_CONTENT"}""")
        }
        assertEquals(HttpStatusCode.OK, alreadyGoneResp.status, alreadyGoneResp.bodyAsText())
        transaction {
            val auditDetail = ModerationAuditLog.selectAll()
                .where { ModerationAuditLog.action eq "REPORT_ACTION_APPLIED" }
                .mapNotNull { it[ModerationAuditLog.detail] }
                .single { it.contains("reportId=$rep2Id") }
            assertTrue(auditDetail.contains("alreadyGone=true"), auditDetail)
        }

        val restrictResp = client.post("/api/moderator/reports/$restrictRepId/action") {
            header(HttpHeaders.Authorization, "Bearer ${moderator.token}")
            contentType(ContentType.Application.Json)
            setBody("""{"action":"RESTRICT_POSTS_7D"}""")
        }
        assertEquals(HttpStatusCode.OK, restrictResp.status, restrictResp.bodyAsText())
        val restrictedUntil = transaction {
            Users.select(Users.postRestrictedUntil).where { Users.id eq author.id }.single()[Users.postRestrictedUntil]
        }
        assertNotNull(restrictedUntil)
        assertTrue(restrictedUntil > System.currentTimeMillis())
    }

    @Test
    fun `admin resolves story reports with delete, alreadyGone flag, idempotency, suspension, and admin ui label`() = testApplication {
        val previousAdmins = System.getProperty("MASTER_ADMINS")
        try {
            application { moduleUnderTest() }
            val admin = client.register("Admin", "sg_admin@example.com")
            val author = client.register("Author", "sg_admin_author@example.com")
            val reporter = client.register("Reporter", "sg_admin_reporter@example.com")
            System.setProperty("MASTER_ADMINS", admin.id)
            val adminToken = client.adminSession(admin.token)

            val activeStoryId = client.createStory(author.token, "Admin delete target", "EVERYONE")["id"]!!.jsonPrimitive.content
            val activeReportId = json.parseToJsonElement(
                client.submitStoryReport(reporter.token, activeStoryId, "垃圾信息").bodyAsText(),
            ).jsonObject["id"]!!.jsonPrimitive.content

            val goneStoryId = client.createStory(author.token, "Expired before review", "EVERYONE")["id"]!!.jsonPrimitive.content
            val goneReportId = json.parseToJsonElement(
                client.submitStoryReport(reporter.token, goneStoryId, "骚扰").bodyAsText(),
            ).jsonObject["id"]!!.jsonPrimitive.content
            transaction { Stories.deleteWhere { Stories.id eq goneStoryId } }

            val suspendStoryId = client.createStory(author.token, "Suspend author target", "EVERYONE")["id"]!!.jsonPrimitive.content
            val suspendReportId = json.parseToJsonElement(
                client.submitStoryReport(reporter.token, suspendStoryId, "违法内容").bodyAsText(),
            ).jsonObject["id"]!!.jsonPrimitive.content

            val listResp = client.get("/api/admin/reports?status=OPEN") {
                header(HttpHeaders.Authorization, "Bearer $adminToken")
            }
            assertEquals(HttpStatusCode.OK, listResp.status, listResp.bodyAsText())
            assertTrue(json.parseToJsonElement(listResp.bodyAsText()).jsonArray.any { it.jsonObject["targetType"]?.jsonPrimitive?.content == "STORY" })

            val deleteResp = client.post("/api/admin/reports/$activeReportId/action") {
                header(HttpHeaders.Authorization, "Bearer $adminToken")
                contentType(ContentType.Application.Json)
                setBody("""{"action":"DELETE_CONTENT","resolutionNote":"admin removed"}""")
            }
            assertEquals(HttpStatusCode.OK, deleteResp.status, deleteResp.bodyAsText())
            assertEquals(0L, transaction { Stories.selectAll().where { Stories.id eq activeStoryId }.count() })

            val repeatResp = client.post("/api/admin/reports/$activeReportId/action") {
                header(HttpHeaders.Authorization, "Bearer $adminToken")
                contentType(ContentType.Application.Json)
                setBody("""{"action":"DELETE_CONTENT"}""")
            }
            assertEquals(HttpStatusCode.OK, repeatResp.status, repeatResp.bodyAsText())
            assertEquals("resolved", json.parseToJsonElement(repeatResp.bodyAsText()).jsonObject["status"]!!.jsonPrimitive.content)

            val goneResp = client.post("/api/admin/reports/$goneReportId/action") {
                header(HttpHeaders.Authorization, "Bearer $adminToken")
                contentType(ContentType.Application.Json)
                setBody("""{"action":"DELETE_CONTENT"}""")
            }
            assertEquals(HttpStatusCode.OK, goneResp.status, goneResp.bodyAsText())
            val goneJson = json.parseToJsonElement(goneResp.bodyAsText()).jsonObject
            assertTrue(goneJson["alreadyGone"]?.jsonPrimitive?.boolean == true, goneResp.bodyAsText())

            val suspendResp = client.post("/api/admin/reports/$suspendReportId/action") {
                header(HttpHeaders.Authorization, "Bearer $adminToken")
                contentType(ContentType.Application.Json)
                setBody("""{"action":"SUSPEND_24H"}""")
            }
            assertEquals(HttpStatusCode.OK, suspendResp.status, suspendResp.bodyAsText())
            val suspendedUntil = transaction {
                Users.select(Users.suspendedUntil).where { Users.id eq author.id }.single()[Users.suspendedUntil]
            }
            assertNotNull(suspendedUntil)
            assertTrue(suspendedUntil > System.currentTimeMillis())

            transaction {
                val details = ModerationAuditLog.selectAll()
                    .where { ModerationAuditLog.action eq "REPORT_ACTION_APPLIED" }
                    .mapNotNull { it[ModerationAuditLog.detail] }
                assertTrue(details.any { it.contains("reportId=$activeReportId") && it.contains("targetType=STORY") && it.contains("targetId=$activeStoryId") })
                assertTrue(details.any { it.contains("reportId=$goneReportId") && it.contains("alreadyGone=true") })
                assertTrue(details.any { it.contains("reportId=$suspendReportId") && it.contains("action=SUSPEND_24H") })
            }
        } finally {
            if (previousAdmins == null) {
                System.clearProperty("MASTER_ADMINS")
            } else {
                System.setProperty("MASTER_ADMINS", previousAdmins)
            }
        }
    }

    @Test
    fun `admin web assets render STORY report label and alreadyGone toast`() = testApplication {
        application { configureAdminAssets() }
        val jsResp = client.get("/admin/assets/admin.js")
        assertEquals(HttpStatusCode.OK, jsResp.status)
        val js = jsResp.bodyAsText()
        assertTrue(js.contains("STORY: '限时动态'"))
        assertTrue(js.contains("res.alreadyGone"))
    }

    private companion object {
        val counter = AtomicInteger()
    }
}
