package com.maodouchat.server

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.ChannelDiscussionLinks
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.model.ChatType
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureRouting
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureSockets
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.SignalingRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.createDefaultUsers
import com.maodouchat.server.service.AiGateway
import com.maodouchat.server.service.CallInviteRateLimiter
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.application.Application
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChannelDiscussionBindingTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun Application.moduleUnderTest() {
        System.setProperty(
            "DATABASE_URL",
            "jdbc:h2:mem:channel-discussion-binding-${counter.incrementAndGet()};DB_CLOSE_DELAY=-1",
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
            ChannelDiscussionTestAiGateway,
            signalingRepo = signalingRepo,
            callInviteRateLimiter = callInviteRateLimiter,
        )
    }

    private suspend fun HttpClient.login(email: String): String =
        (json.parseToJsonElement(
            post("/api/auth/login") {
                contentType(ContentType.Application.Json)
                setBody("""{"email":"$email","password":"password123"}""")
            }.bodyAsText(),
        ) as JsonObject)["token"]!!.jsonPrimitive.content

    private fun parseJson(body: String): JsonObject = json.parseToJsonElement(body).jsonObject

    private fun seedFixtures() {
        val now = System.currentTimeMillis()
        transaction {
            // 频道 ch_1：alice(u2)=OWNER，bob(u3)=ADMIN，charlie/elena(u4)=非成员
            Chats.insert {
                it[id] = "ch_1"
                it[isGroup] = true
                it[chatType] = ChatType.CHANNEL
                it[groupName] = "News"
            }
            ChatParticipants.insert {
                it[chatId] = "ch_1"
                it[userId] = "u2"
                it[role] = "OWNER"
                it[joinedAt] = now
            }
            ChatParticipants.insert {
                it[chatId] = "ch_1"
                it[userId] = "u3"
                it[role] = "ADMIN"
                it[joinedAt] = now
            }

            // 另一个频道 ch_2：验证 groupId 指向频道会被拒绝
            Chats.insert {
                it[id] = "ch_2"
                it[isGroup] = true
                it[chatType] = ChatType.CHANNEL
                it[groupName] = "Other Channel"
            }
            ChatParticipants.insert {
                it[chatId] = "ch_2"
                it[userId] = "u2"
                it[role] = "OWNER"
                it[joinedAt] = now
            }

            // 普通群 grp_admin：alice(u2)=ADMIN
            Chats.insert {
                it[id] = "grp_admin"
                it[isGroup] = true
                it[chatType] = ChatType.GROUP
                it[groupName] = "Discussion A"
            }
            ChatParticipants.insert {
                it[chatId] = "grp_admin"
                it[userId] = "u3"
                it[role] = "OWNER"
                it[joinedAt] = now
            }
            ChatParticipants.insert {
                it[chatId] = "grp_admin"
                it[userId] = "u2"
                it[role] = "ADMIN"
                it[joinedAt] = now
            }

            // 普通群 grp_owner：alice(u2)=OWNER（用于覆盖绑定幂等测试）
            Chats.insert {
                it[id] = "grp_owner"
                it[isGroup] = true
                it[chatType] = ChatType.GROUP
                it[groupName] = "Discussion B"
            }
            ChatParticipants.insert {
                it[chatId] = "grp_owner"
                it[userId] = "u2"
                it[role] = "OWNER"
                it[joinedAt] = now
            }

            // 普通群 grp_member：alice(u2)=MEMBER（无群管理权限）
            Chats.insert {
                it[id] = "grp_member"
                it[isGroup] = true
                it[chatType] = ChatType.GROUP
                it[groupName] = "Discussion Member Only"
            }
            ChatParticipants.insert {
                it[chatId] = "grp_member"
                it[userId] = "u3"
                it[role] = "OWNER"
                it[joinedAt] = now
            }
            ChatParticipants.insert {
                it[chatId] = "grp_member"
                it[userId] = "u2"
                it[role] = "MEMBER"
                it[joinedAt] = now
            }

            // 私聊 dm_1：isGroup=false, chatType=DIRECT
            Chats.insert {
                it[id] = "dm_1"
                it[isGroup] = false
                it[chatType] = ChatType.DIRECT
            }
            ChatParticipants.insert {
                it[chatId] = "dm_1"
                it[userId] = "u2"
                it[role] = "OWNER"
                it[joinedAt] = now
            }
            // 畸形群 grp_flag_false：isGroup=false 但 chatType=GROUP
            Chats.insert {
                it[id] = "grp_flag_false"
                it[isGroup] = false
                it[chatType] = ChatType.GROUP
                it[groupName] = "Malformed"
            }
            ChatParticipants.insert {
                it[chatId] = "grp_flag_false"
                it[userId] = "u2"
                it[role] = "OWNER"
                it[joinedAt] = now
            }
        }
    }

    @Test
    fun `channel owner with group admin can bind and overwrite idempotently and members can read`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }

        val aliceToken = client.login("alice@example.com")
        val bobToken = client.login("bob@example.com")

        // 未绑定时成员 GET → bound=false, groupId=null
        val initialGet = client.get("/api/channels/ch_1/discussion-group") {
            header(HttpHeaders.Authorization, "Bearer $bobToken")
        }
        assertEquals(HttpStatusCode.OK, initialGet.status)
        val initialBody = parseJson(initialGet.bodyAsText())
        assertEquals("ch_1", initialBody["channelId"]!!.jsonPrimitive.content)
        assertFalse(initialBody["bound"]!!.jsonPrimitive.boolean)
        assertEquals(JsonNull, initialBody["groupId"])

        // 绑定 grp_admin（alice 是频道 OWNER 且是群 ADMIN）
        val bindResp = client.put("/api/channels/ch_1/discussion-group") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
            contentType(ContentType.Application.Json)
            setBody("""{"groupId":"grp_admin"}""")
        }
        assertEquals(HttpStatusCode.OK, bindResp.status)
        val bindBody = parseJson(bindResp.bodyAsText())
        assertTrue(bindBody["ok"]!!.jsonPrimitive.boolean)
        assertEquals("ch_1", bindBody["channelId"]!!.jsonPrimitive.content)
        assertEquals("grp_admin", bindBody["groupId"]!!.jsonPrimitive.content)

        // 频道成员 bob 可读回绑定结果
        val getResp = client.get("/api/channels/ch_1/discussion-group") {
            header(HttpHeaders.Authorization, "Bearer $bobToken")
        }
        assertEquals(HttpStatusCode.OK, getResp.status)
        val getBody = parseJson(getResp.bodyAsText())
        assertEquals("ch_1", getBody["channelId"]!!.jsonPrimitive.content)
        assertTrue(getBody["bound"]!!.jsonPrimitive.boolean)
        assertEquals("grp_admin", getBody["groupId"]!!.jsonPrimitive.content)

        val firstBoundAt = transaction {
            ChannelDiscussionLinks.selectAll()
                .where { ChannelDiscussionLinks.channelId eq "ch_1" }
                .single()[ChannelDiscussionLinks.boundAt]
        }

        // 重复 PUT 覆盖 groupId/boundAt（幂等 upsert）
        Thread.sleep(5)
        val overwriteResp = client.put("/api/channels/ch_1/discussion-group") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
            contentType(ContentType.Application.Json)
            setBody("""{"groupId":"grp_owner"}""")
        }
        assertEquals(HttpStatusCode.OK, overwriteResp.status)
        val overwriteBody = parseJson(overwriteResp.bodyAsText())
        assertEquals("grp_owner", overwriteBody["groupId"]!!.jsonPrimitive.content)

        transaction {
            val rows = ChannelDiscussionLinks.selectAll().toList()
            assertEquals(1, rows.size)
            assertEquals("grp_owner", rows.single()[ChannelDiscussionLinks.groupId])
            assertEquals("u2", rows.single()[ChannelDiscussionLinks.boundBy])
            assertTrue(rows.single()[ChannelDiscussionLinks.boundAt] >= firstBoundAt)
        }
    }

    @Test
    fun `non-owner of channel gets 403 on bind and delete`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }

        val bobToken = client.login("bob@example.com")     // ch_1 ADMIN, grp_admin OWNER
        val elenaToken = client.login("elena@example.com") // 非成员

        val bobPut = client.put("/api/channels/ch_1/discussion-group") {
            header(HttpHeaders.Authorization, "Bearer $bobToken")
            contentType(ContentType.Application.Json)
            setBody("""{"groupId":"grp_admin"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, bobPut.status)
        assertEquals("需要频道主权限", parseJson(bobPut.bodyAsText())["error"]!!.jsonPrimitive.content)

        val elenaPut = client.put("/api/channels/ch_1/discussion-group") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
            contentType(ContentType.Application.Json)
            setBody("""{"groupId":"grp_admin"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, elenaPut.status)

        val bobDelete = client.delete("/api/channels/ch_1/discussion-group") {
            header(HttpHeaders.Authorization, "Bearer $bobToken")
        }
        assertEquals(HttpStatusCode.Forbidden, bobDelete.status)
        assertEquals("需要频道主权限", parseJson(bobDelete.bodyAsText())["error"]!!.jsonPrimitive.content)
    }

    @Test
    fun `non-channel chatId returns 400 and missing chatId returns 404`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }

        val aliceToken = client.login("alice@example.com")

        val groupPut = client.put("/api/channels/grp_owner/discussion-group") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
            contentType(ContentType.Application.Json)
            setBody("""{"groupId":"grp_admin"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, groupPut.status)
        assertEquals("仅频道可绑定讨论群", parseJson(groupPut.bodyAsText())["error"]!!.jsonPrimitive.content)

        val dmGet = client.get("/api/channels/dm_1/discussion-group") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.BadRequest, dmGet.status)
        assertEquals("仅频道可绑定讨论群", parseJson(dmGet.bodyAsText())["error"]!!.jsonPrimitive.content)

        val missingDelete = client.delete("/api/channels/ch_missing/discussion-group") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.NotFound, missingDelete.status)
    }

    @Test
    fun `groupId pointing to channel, non-group, malformed flag, or missing chat is rejected`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }

        val aliceToken = client.login("alice@example.com")

        // groupId 指向频道
        val channelAsGroup = client.put("/api/channels/ch_1/discussion-group") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
            contentType(ContentType.Application.Json)
            setBody("""{"groupId":"ch_2"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, channelAsGroup.status)
        assertEquals("讨论群必须是普通群聊", parseJson(channelAsGroup.bodyAsText())["error"]!!.jsonPrimitive.content)

        // groupId 指向私聊
        val dmAsGroup = client.put("/api/channels/ch_1/discussion-group") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
            contentType(ContentType.Application.Json)
            setBody("""{"groupId":"dm_1"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, dmAsGroup.status)
        assertEquals("讨论群必须是普通群聊", parseJson(dmAsGroup.bodyAsText())["error"]!!.jsonPrimitive.content)

        // groupId 指向 isGroup=false 的畸形行
        val malformedGroup = client.put("/api/channels/ch_1/discussion-group") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
            contentType(ContentType.Application.Json)
            setBody("""{"groupId":"grp_flag_false"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, malformedGroup.status)
        assertEquals("讨论群必须是普通群聊", parseJson(malformedGroup.bodyAsText())["error"]!!.jsonPrimitive.content)

        // groupId 不存在
        val missingGroup = client.put("/api/channels/ch_1/discussion-group") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
            contentType(ContentType.Application.Json)
            setBody("""{"groupId":"grp_missing"}""")
        }
        assertEquals(HttpStatusCode.NotFound, missingGroup.status)
        assertEquals("讨论群不存在", parseJson(missingGroup.bodyAsText())["error"]!!.jsonPrimitive.content)
    }

    @Test
    fun `caller without admin role in target discussion group gets 403`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }

        val aliceToken = client.login("alice@example.com")

        val resp = client.put("/api/channels/ch_1/discussion-group") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
            contentType(ContentType.Application.Json)
            setBody("""{"groupId":"grp_member"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, resp.status)
        assertEquals("需要讨论群管理员权限", parseJson(resp.bodyAsText())["error"]!!.jsonPrimitive.content)
    }

    @Test
    fun `delete is idempotent for both bound and unbound channels`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }

        val aliceToken = client.login("alice@example.com")

        // 无绑定时删除 → unbound=false
        val unboundDelete = client.delete("/api/channels/ch_1/discussion-group") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.OK, unboundDelete.status)
        val unboundBody = parseJson(unboundDelete.bodyAsText())
        assertTrue(unboundBody["ok"]!!.jsonPrimitive.boolean)
        assertFalse(unboundBody["unbound"]!!.jsonPrimitive.boolean)

        // 绑定后删除 → unbound=true
        val bindResp = client.put("/api/channels/ch_1/discussion-group") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
            contentType(ContentType.Application.Json)
            setBody("""{"groupId":"grp_admin"}""")
        }
        assertEquals(HttpStatusCode.OK, bindResp.status)

        val boundDelete = client.delete("/api/channels/ch_1/discussion-group") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.OK, boundDelete.status)
        val boundBody = parseJson(boundDelete.bodyAsText())
        assertTrue(boundBody["ok"]!!.jsonPrimitive.boolean)
        assertTrue(boundBody["unbound"]!!.jsonPrimitive.boolean)

        // 再次删除 → unbound=false
        val secondDelete = client.delete("/api/channels/ch_1/discussion-group") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.OK, secondDelete.status)
        val secondBody = parseJson(secondDelete.bodyAsText())
        assertTrue(secondBody["ok"]!!.jsonPrimitive.boolean)
        assertFalse(secondBody["unbound"]!!.jsonPrimitive.boolean)

        val getAfterDelete = client.get("/api/channels/ch_1/discussion-group") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.OK, getAfterDelete.status)
        assertFalse(parseJson(getAfterDelete.bodyAsText())["bound"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun `non-member GET returns 403 and unauthenticated requests return 401`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }

        assertEquals(
            HttpStatusCode.Unauthorized,
            client.put("/api/channels/ch_1/discussion-group") {
                contentType(ContentType.Application.Json)
                setBody("""{"groupId":"grp_admin"}""")
            }.status,
        )
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/channels/ch_1/discussion-group").status)
        assertEquals(HttpStatusCode.Unauthorized, client.delete("/api/channels/ch_1/discussion-group").status)

        val elenaToken = client.login("elena@example.com")
        val getResp = client.get("/api/channels/ch_1/discussion-group") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
        }
        assertEquals(HttpStatusCode.Forbidden, getResp.status)
        assertEquals("非频道成员无权访问", parseJson(getResp.bodyAsText())["error"]!!.jsonPrimitive.content)
    }

    private companion object {
        val counter = AtomicInteger()
    }
}

private object ChannelDiscussionTestAiGateway : AiGateway {
    override val model: String = "test-model"
}
