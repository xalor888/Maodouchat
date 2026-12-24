package com.maodouchat.server

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.ChannelDiscussionLinks
import com.maodouchat.server.db.ChannelPostComments
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.ServiceMessages
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.messaging.v2.MessagingV2RecordClass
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
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.update
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChannelPostCommentRouteTest {

    private val json = Json { ignoreUnknownKeys = true }
    private val commentIdRegex = Regex("^cmt_[0-9a-f]{16}$")

    private fun Application.moduleUnderTest() {
        System.setProperty(
            "DATABASE_URL",
            "jdbc:h2:mem:channel-post-comment-${counter.incrementAndGet()};DB_CLOSE_DELAY=-1",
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
            ChannelPostCommentTestAiGateway,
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
            // 频道 ch_bound：alice(u2)=OWNER，bob(u3)=MEMBER；已绑定讨论群 grp_disc
            Chats.insert {
                it[id] = "ch_bound"
                it[isGroup] = true
                it[chatType] = ChatType.CHANNEL
                it[groupName] = "Bound Channel"
            }
            ChatParticipants.insert {
                it[chatId] = "ch_bound"
                it[userId] = "u2"
                it[role] = "OWNER"
                it[joinedAt] = now
            }
            ChatParticipants.insert {
                it[chatId] = "ch_bound"
                it[userId] = "u3"
                it[role] = "MEMBER"
                it[joinedAt] = now
            }

            // 讨论群 grp_disc：alice(u2)=OWNER，elena(u4)=MEMBER；bob(u3) 不是讨论群成员
            Chats.insert {
                it[id] = "grp_disc"
                it[isGroup] = true
                it[chatType] = ChatType.GROUP
                it[groupName] = "Discussion Group"
            }
            ChatParticipants.insert {
                it[chatId] = "grp_disc"
                it[userId] = "u2"
                it[role] = "OWNER"
                it[joinedAt] = now
            }
            ChatParticipants.insert {
                it[chatId] = "grp_disc"
                it[userId] = "u4"
                it[role] = "MEMBER"
                it[joinedAt] = now
            }
            ChannelDiscussionLinks.insert {
                it[channelId] = "ch_bound"
                it[groupId] = "grp_disc"
                it[boundBy] = "u2"
                it[boundAt] = now
            }

            // 未绑定讨论群的频道 ch_unbound
            Chats.insert {
                it[id] = "ch_unbound"
                it[isGroup] = true
                it[chatType] = ChatType.CHANNEL
                it[groupName] = "Unbound Channel"
            }
            ChatParticipants.insert {
                it[chatId] = "ch_unbound"
                it[userId] = "u2"
                it[role] = "OWNER"
                it[joinedAt] = now
            }

            // 另一个频道 ch_other：验证跨频道 postId 归属校验
            Chats.insert {
                it[id] = "ch_other"
                it[isGroup] = true
                it[chatType] = ChatType.CHANNEL
                it[groupName] = "Other Channel"
            }

            // ch_bound 下的正常人类 E2EE 帖子（messaging_v2_messages）
            MessagingV2Messages.insert {
                it[id] = "post_1"
                it[conversationId] = "ch_bound"
                it[senderUserId] = "u2"
                it[senderDeviceId] = 1
                it[kind] = "E2EE"
                it[recordClass] = MessagingV2RecordClass.MESSAGE
                it[clientTimestamp] = now
                it[serverTimestamp] = now
                it[requestDigest] = "digest_post_1"
            }
            // ch_bound 下的已软删 bot 帖子（service_messages.deleted_at != null 且 V2 行仍在）
            MessagingV2Messages.insert {
                it[id] = "post_deleted_bot"
                it[conversationId] = "ch_bound"
                it[senderUserId] = "bot_news"
                it[senderDeviceId] = 0
                it[kind] = "SERVICE"
                it[recordClass] = MessagingV2RecordClass.MESSAGE
                it[clientTimestamp] = now
                it[serverTimestamp] = now
                it[requestDigest] = "digest_post_deleted"
            }
            ServiceMessages.insert {
                it[id] = "post_deleted_bot"
                it[chatId] = "ch_bound"
                it[senderId] = "u2"
                it[content] = ""
                it[type] = "TEXT"
                it[timestamp] = now
                it[deletedAt] = now
            }
            // ch_other 下的帖子（用于验证跨频道 postId 返回 404）
            MessagingV2Messages.insert {
                it[id] = "post_other_channel"
                it[conversationId] = "ch_other"
                it[senderUserId] = "u2"
                it[senderDeviceId] = 1
                it[kind] = "E2EE"
                it[recordClass] = MessagingV2RecordClass.MESSAGE
                it[clientTimestamp] = now
                it[serverTimestamp] = now
                it[requestDigest] = "digest_post_other"
            }
            // ch_bound 下的 EVENT 记录（非可见帖子）
            MessagingV2Messages.insert {
                it[id] = "event_not_post"
                it[conversationId] = "ch_bound"
                it[senderUserId] = "bot_news"
                it[senderDeviceId] = 0
                it[kind] = "SERVICE"
                it[recordClass] = MessagingV2RecordClass.EVENT
                it[clientTimestamp] = now
                it[serverTimestamp] = now
                it[requestDigest] = "digest_event"
            }
        }
    }

    @Test
    fun `discussion group member can post comment and read it back`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }
        val elenaToken = client.login("elena@example.com")

        val postResp = client.post("/api/channels/ch_bound/posts/post_1/comments") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"  第一条评论  "}""")
        }
        assertEquals(HttpStatusCode.Created, postResp.status)
        val postBody = parseJson(postResp.bodyAsText())
        assertTrue(postBody["ok"]!!.jsonPrimitive.boolean)
        val commentId = postBody["commentId"]!!.jsonPrimitive.content
        assertTrue(commentIdRegex.matches(commentId), "unexpected commentId: $commentId")
        val createdAt = postBody["createdAt"]!!.jsonPrimitive.long
        assertTrue(createdAt > 0L)

        val getResp = client.get("/api/channels/ch_bound/posts/post_1/comments") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
        }
        assertEquals(HttpStatusCode.OK, getResp.status)
        val getBody = parseJson(getResp.bodyAsText())
        assertFalse(getBody["hasMore"]!!.jsonPrimitive.boolean)
        val comments = getBody["comments"]!!.jsonArray
        assertEquals(1, comments.size)
        val item = comments[0].jsonObject
        assertEquals(commentId, item["id"]!!.jsonPrimitive.content)
        assertEquals("u4", item["authorId"]!!.jsonPrimitive.content)
        assertEquals("第一条评论", item["text"]!!.jsonPrimitive.content)
        assertEquals(createdAt, item["createdAt"]!!.jsonPrimitive.long)
        assertEquals(JsonNull, item["editedAt"])
        // `canDelete` 是 B7 新增字段（服务端裁定的可删除性）：作者本人应为 true。
        // 这是**语义扩展**而非断言放宽——字段集合仍然逐字比对，只是多了这个必须存在的键。
        assertTrue(item["canDelete"]!!.jsonPrimitive.boolean)
        assertEquals(
            listOf("id", "authorId", "text", "createdAt", "editedAt", "canDelete"),
            item.keys.toList(),
        )
        // 列表响应带该帖未软删评论的**总数**（客户端角标用），与分页无关
        assertEquals(1L, getBody["total"]!!.jsonPrimitive.long)

        // B7：新评论会给频道 OWNER/ADMIN（排除作者本人）写一条 CHANNEL_COMMENT 用户事件
        val adminEvents = com.maodouchat.server.repository.UserSyncRepository()
            .eventsSince(userId = "u2", deviceId = 1, sincePts = 0L, limit = 100)
            .events
            .filter { it.kind == "CHANNEL_COMMENT" }
        assertTrue(adminEvents.any { it.payloadRef == commentId }, "channel owner should get CHANNEL_COMMENT event")
        val authorEvents = com.maodouchat.server.repository.UserSyncRepository()
            .eventsSince(userId = "u4", deviceId = 1, sincePts = 0L, limit = 100)
            .events
            .filter { it.kind == "CHANNEL_COMMENT" }
        assertTrue(authorEvents.none { it.payloadRef == commentId }, "comment author must not be notified for own comment")
    }

    @Test
    fun `list total counts all comments while page stays limited and deletion reduces total`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }
        val elenaToken = client.login("elena@example.com")
        repeat(3) { i ->
            val resp = client.post("/api/channels/ch_bound/posts/post_1/comments") {
                header(HttpHeaders.Authorization, "Bearer $elenaToken")
                contentType(ContentType.Application.Json)
                setBody("""{"text":"c$i"}""")
            }
            assertEquals(HttpStatusCode.Created, resp.status)
        }
        val page1 = client.get("/api/channels/ch_bound/posts/post_1/comments?limit=2") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
        }
        assertEquals(HttpStatusCode.OK, page1.status)
        val body1 = parseJson(page1.bodyAsText())
        assertEquals(2, body1["comments"]!!.jsonArray.size)
        assertTrue(body1["hasMore"]!!.jsonPrimitive.boolean)
        assertEquals(3L, body1["total"]!!.jsonPrimitive.long)

        // 软删一条后 total 应减到 2
        val victim = body1["comments"]!!.jsonArray[0].jsonObject["id"]!!.jsonPrimitive.content
        val del = client.delete("/api/channels/ch_bound/posts/post_1/comments/$victim") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
        }
        assertEquals(HttpStatusCode.OK, del.status)
        val page2 = client.get("/api/channels/ch_bound/posts/post_1/comments?limit=2") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
        }
        assertEquals(2L, parseJson(page2.bodyAsText())["total"]!!.jsonPrimitive.long)
    }

    /**
     * 拉黑语义：**评论列表与 total 用同一套过滤**。
     *
     * 背景（Round 353 核实的不一致）：产品内其他面都按"双向拉黑"过滤——动态 feed
     * （`Posts.authorId notInList blockedUserIds` + `isPostVisibleTo`）、群玩法读
     * （`PollQueries`/`GroupChainQueries`/`GroupPkQueries`/`CheckinReads`）、动态事件扇出
     * （`PostBroadcastVisibilityTest` 三条用例）——唯独频道评论列表此前不过滤。
     *
     * 本用例同时钉住两件事：① 被拉黑作者的评论**不再出现在列表里**；
     * ② `total` **同步下降**。只做①会造出"显示 2 条、列出 1 条"的新不一致，那是更糟的 bug。
     */
    @Test
    fun `blocked author comments are hidden from the list and from total`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }
        val alice = client.login("alice@example.com")   // u2，讨论群成员
        val elena = client.login("elena@example.com")   // u4，讨论群成员

        // 两人各发一条
        listOf(alice, elena).forEachIndexed { i, token ->
            val resp = client.post("/api/channels/ch_bound/posts/post_1/comments") {
                header(HttpHeaders.Authorization, "Bearer $token")
                contentType(ContentType.Application.Json)
                setBody("""{"text":"c$i"}""")
            }
            assertEquals(HttpStatusCode.Created, resp.status, resp.bodyAsText())
        }

        val before = parseJson(
            client.get("/api/channels/ch_bound/posts/post_1/comments") {
                header(HttpHeaders.Authorization, "Bearer $elena")
            }.bodyAsText()
        )
        assertEquals(2, before["comments"]!!.jsonArray.size, "拉黑前应看到两条：${before}")
        assertEquals(2L, before["total"]!!.jsonPrimitive.long, "拉黑前 total 应为 2：${before}")

        // elena 拉黑 alice（u2）
        val block = client.post("/api/users/block/u2") {
            header(HttpHeaders.Authorization, "Bearer $elena")
        }
        assertEquals(HttpStatusCode.OK, block.status, "拉黑应成功：${block.bodyAsText()}")

        val after = parseJson(
            client.get("/api/channels/ch_bound/posts/post_1/comments") {
                header(HttpHeaders.Authorization, "Bearer $elena")
            }.bodyAsText()
        )
        val rows = after["comments"]!!.jsonArray
        assertEquals(1, rows.size, "拉黑后应只剩 elena 自己那条：${after}")
        assertEquals(
            "u4",
            rows[0].jsonObject["authorId"]!!.jsonPrimitive.content,
            "剩下的必须是被拉黑者以外的那条：${after}",
        )
        assertEquals(
            1L,
            after["total"]!!.jsonPrimitive.long,
            "**total 必须与列表同口径**（只过滤列表不过滤计数会造成\"显示 2 条、列出 1 条\"）：${after}",
        )
    }

    @Test
    fun `unbound channel returns 409 DISCUSSION_GROUP_NOT_BOUND`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }
        val aliceToken = client.login("alice@example.com")

        val postResp = client.post("/api/channels/ch_unbound/posts/post_1/comments") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"hello"}""")
        }
        assertEquals(HttpStatusCode.Conflict, postResp.status)
        assertEquals("DISCUSSION_GROUP_NOT_BOUND", parseJson(postResp.bodyAsText())["code"]!!.jsonPrimitive.content)

        val getResp = client.get("/api/channels/ch_unbound/posts/post_1/comments") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.Conflict, getResp.status)
        assertEquals("DISCUSSION_GROUP_NOT_BOUND", parseJson(getResp.bodyAsText())["code"]!!.jsonPrimitive.content)

        // 频道不存在 / 非频道分别返回 404 / 400
        val missingResp = client.get("/api/channels/ch_missing/posts/post_1/comments") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.NotFound, missingResp.status)
        assertEquals("CHANNEL_NOT_FOUND", parseJson(missingResp.bodyAsText())["code"]!!.jsonPrimitive.content)

        val notChannelResp = client.post("/api/channels/grp_disc/posts/post_1/comments") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"hello"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, notChannelResp.status)
        assertEquals("NOT_A_CHANNEL", parseJson(notChannelResp.bodyAsText())["code"]!!.jsonPrimitive.content)
    }

    @Test
    fun `post not belonging to channel or deleted returns 404 POST_NOT_FOUND`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }
        val aliceToken = client.login("alice@example.com")

        for (badPostId in listOf("post_missing", "post_other_channel", "post_deleted_bot", "event_not_post")) {
            val postResp = client.post("/api/channels/ch_bound/posts/$badPostId/comments") {
                header(HttpHeaders.Authorization, "Bearer $aliceToken")
                contentType(ContentType.Application.Json)
                setBody("""{"text":"check"}""")
            }
            assertEquals(HttpStatusCode.NotFound, postResp.status, "POST expected 404 for $badPostId")
            assertEquals("POST_NOT_FOUND", parseJson(postResp.bodyAsText())["code"]!!.jsonPrimitive.content)

            val getResp = client.get("/api/channels/ch_bound/posts/$badPostId/comments") {
                header(HttpHeaders.Authorization, "Bearer $aliceToken")
            }
            assertEquals(HttpStatusCode.NotFound, getResp.status, "GET expected 404 for $badPostId")
            assertEquals("POST_NOT_FOUND", parseJson(getResp.bodyAsText())["code"]!!.jsonPrimitive.content)
        }
    }

    @Test
    fun `non member of discussion group gets 403 DISCUSSION_GROUP_MEMBER_REQUIRED`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }
        // bob(u3) 是频道成员，但不是绑定讨论群 grp_disc 的成员
        val bobToken = client.login("bob@example.com")

        val postResp = client.post("/api/channels/ch_bound/posts/post_1/comments") {
            header(HttpHeaders.Authorization, "Bearer $bobToken")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"try comment"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, postResp.status)
        assertEquals("DISCUSSION_GROUP_MEMBER_REQUIRED", parseJson(postResp.bodyAsText())["code"]!!.jsonPrimitive.content)

        val getResp = client.get("/api/channels/ch_bound/posts/post_1/comments") {
            header(HttpHeaders.Authorization, "Bearer $bobToken")
        }
        assertEquals(HttpStatusCode.Forbidden, getResp.status)
        assertEquals("DISCUSSION_GROUP_MEMBER_REQUIRED", parseJson(getResp.bodyAsText())["code"]!!.jsonPrimitive.content)
    }

    @Test
    fun `empty or oversized comment text returns 400 INVALID_COMMENT`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }
        val aliceToken = client.login("alice@example.com")

        val emptyResp = client.post("/api/channels/ch_bound/posts/post_1/comments") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"   \n\t  "}""")
        }
        assertEquals(HttpStatusCode.BadRequest, emptyResp.status)
        assertEquals("INVALID_COMMENT", parseJson(emptyResp.bodyAsText())["code"]!!.jsonPrimitive.content)

        val tooLong = "a".repeat(2001)
        val tooLongResp = client.post("/api/channels/ch_bound/posts/post_1/comments") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"$tooLong"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, tooLongResp.status)
        assertEquals("INVALID_COMMENT", parseJson(tooLongResp.bodyAsText())["code"]!!.jsonPrimitive.content)
    }

    @Test
    fun `pagination with limit and before returns all comments without duplicates or gaps`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }
        val aliceToken = client.login("alice@example.com")

        val createdIds = mutableListOf<String>()
        for (i in 1..3) {
            val resp = client.post("/api/channels/ch_bound/posts/post_1/comments") {
                header(HttpHeaders.Authorization, "Bearer $aliceToken")
                contentType(ContentType.Application.Json)
                setBody("""{"text":"comment #$i"}""")
            }
            assertEquals(HttpStatusCode.Created, resp.status)
            createdIds += parseJson(resp.bodyAsText())["commentId"]!!.jsonPrimitive.content
            delay(5L) // 确保三条评论的 createdAt 严格递增，便于仅用 before 游标翻页
        }

        // 注入一条软删评论，确认列表查询不会返回它
        transaction {
            val now = System.currentTimeMillis()
            ChannelPostComments.insert {
                it[id] = "cmt_000000000000dead"
                it[channelId] = "ch_bound"
                it[postId] = "post_1"
                it[authorId] = "u2"
                it[content] = "deleted"
                it[createdAt] = now + 1000
                it[deletedAt] = now + 1000
            }
        }

        val page1Resp = client.get("/api/channels/ch_bound/posts/post_1/comments?limit=2") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.OK, page1Resp.status)
        val page1Body = parseJson(page1Resp.bodyAsText())
        assertTrue(page1Body["hasMore"]!!.jsonPrimitive.boolean)
        val page1 = page1Body["comments"]!!.jsonArray
        assertEquals(2, page1.size)
        val page1Ids = page1.map { it.jsonObject["id"]!!.jsonPrimitive.content }
        assertEquals(listOf(createdIds[2], createdIds[1]), page1Ids)

        val beforeCursor = page1[1].jsonObject["createdAt"]!!.jsonPrimitive.long
        val page2Resp = client.get("/api/channels/ch_bound/posts/post_1/comments?limit=2&before=$beforeCursor") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.OK, page2Resp.status)
        val page2Body = parseJson(page2Resp.bodyAsText())
        assertFalse(page2Body["hasMore"]!!.jsonPrimitive.boolean)
        val page2 = page2Body["comments"]!!.jsonArray
        assertEquals(1, page2.size)
        val page2Ids = page2.map { it.jsonObject["id"]!!.jsonPrimitive.content }
        assertEquals(listOf(createdIds[0]), page2Ids)

        // 无重无漏
        val combined = page1Ids + page2Ids
        assertEquals(3, combined.toSet().size)
        assertEquals(createdIds.reversed(), combined)
    }

    @Test
    fun `posting comments is rate limited at 30 per minute per user`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }
        val elenaToken = client.login("elena@example.com")

        repeat(30) { idx ->
            val resp = client.post("/api/channels/ch_bound/posts/post_1/comments") {
                header(HttpHeaders.Authorization, "Bearer $elenaToken")
                contentType(ContentType.Application.Json)
                setBody("""{"text":"rate-$idx"}""")
            }
            assertEquals(HttpStatusCode.Created, resp.status, "request #$idx should succeed")
        }
        val limited = client.post("/api/channels/ch_bound/posts/post_1/comments") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"rate-overflow"}""")
        }
        assertEquals(HttpStatusCode.TooManyRequests, limited.status)
    }

    @Test
    fun `author can edit comment and get returns updated text without changing createdAt`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }
        val elenaToken = client.login("elena@example.com")

        val postResp = client.post("/api/channels/ch_bound/posts/post_1/comments") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"原始评论"}""")
        }
        assertEquals(HttpStatusCode.Created, postResp.status)
        val postBody = parseJson(postResp.bodyAsText())
        val commentId = postBody["commentId"]!!.jsonPrimitive.content
        val createdAt = postBody["createdAt"]!!.jsonPrimitive.long

        val beforeEditGetResp = client.get("/api/channels/ch_bound/posts/post_1/comments?limit=10") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
        }
        assertEquals(HttpStatusCode.OK, beforeEditGetResp.status)
        val beforeEditItem = parseJson(beforeEditGetResp.bodyAsText())["comments"]!!.jsonArray[0].jsonObject
        assertEquals(JsonNull, beforeEditItem["editedAt"])
        assertTrue(beforeEditItem["canDelete"]!!.jsonPrimitive.boolean, "作者本人应可删除")
        assertEquals(
            listOf("id", "authorId", "text", "createdAt", "editedAt", "canDelete"),
            beforeEditItem.keys.toList(),
        )

        val editResp = client.put("/api/channels/ch_bound/posts/post_1/comments/$commentId") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"  修改后的评论  "}""")
        }
        assertEquals(HttpStatusCode.OK, editResp.status)
        val editBody = parseJson(editResp.bodyAsText())
        assertTrue(editBody["ok"]!!.jsonPrimitive.boolean)
        assertEquals(commentId, editBody["commentId"]!!.jsonPrimitive.content)
        val updatedAt = editBody["updatedAt"]!!.jsonPrimitive.long
        assertTrue(updatedAt >= createdAt)

        val getResp = client.get("/api/channels/ch_bound/posts/post_1/comments?limit=10") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
        }
        assertEquals(HttpStatusCode.OK, getResp.status)
        val comments = parseJson(getResp.bodyAsText())["comments"]!!.jsonArray
        assertEquals(1, comments.size)
        val item = comments[0].jsonObject
        assertEquals(commentId, item["id"]!!.jsonPrimitive.content)
        assertEquals("u4", item["authorId"]!!.jsonPrimitive.content)
        assertEquals("修改后的评论", item["text"]!!.jsonPrimitive.content)
        assertEquals(createdAt, item["createdAt"]!!.jsonPrimitive.long)
        // 编辑时间已落库：GET 列表返回持久化的 editedAt，且与 PUT 响应的 updatedAt 一致
        assertEquals(updatedAt, item["editedAt"]!!.jsonPrimitive.long)
        assertTrue(item["canDelete"]!!.jsonPrimitive.boolean, "作者本人应可删除")
        assertEquals(
            listOf("id", "authorId", "text", "createdAt", "editedAt", "canDelete"),
            item.keys.toList(),
        )
        assertFalse(item.containsKey("updatedAt"))
    }

    @Test
    fun `non author cannot edit comment even if channel owner`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }
        val elenaToken = client.login("elena@example.com")
        val aliceToken = client.login("alice@example.com")

        val postResp = client.post("/api/channels/ch_bound/posts/post_1/comments") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"elena 原文"}""")
        }
        assertEquals(HttpStatusCode.Created, postResp.status)
        val commentId = parseJson(postResp.bodyAsText())["commentId"]!!.jsonPrimitive.content

        val editResp = client.put("/api/channels/ch_bound/posts/post_1/comments/$commentId") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"alice 尝试篡改"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, editResp.status)
        assertEquals("COMMENT_AUTHOR_REQUIRED", parseJson(editResp.bodyAsText())["code"]!!.jsonPrimitive.content)

        val getResp = client.get("/api/channels/ch_bound/posts/post_1/comments") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
        }
        assertEquals(HttpStatusCode.OK, getResp.status)
        val item = parseJson(getResp.bodyAsText())["comments"]!!.jsonArray[0].jsonObject
        assertEquals("elena 原文", item["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun `soft deleted comment cannot be edited or deleted again`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }
        val elenaToken = client.login("elena@example.com")

        val postResp = client.post("/api/channels/ch_bound/posts/post_1/comments") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"待删除评论"}""")
        }
        assertEquals(HttpStatusCode.Created, postResp.status)
        val commentId = parseJson(postResp.bodyAsText())["commentId"]!!.jsonPrimitive.content

        val firstDelete = client.delete("/api/channels/ch_bound/posts/post_1/comments/$commentId") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
        }
        assertEquals(HttpStatusCode.OK, firstDelete.status)

        val editDeleted = client.put("/api/channels/ch_bound/posts/post_1/comments/$commentId") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"复活失败"}""")
        }
        assertEquals(HttpStatusCode.NotFound, editDeleted.status)
        assertEquals("COMMENT_NOT_FOUND", parseJson(editDeleted.bodyAsText())["code"]!!.jsonPrimitive.content)

        val secondDelete = client.delete("/api/channels/ch_bound/posts/post_1/comments/$commentId") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
        }
        assertEquals(HttpStatusCode.NotFound, secondDelete.status)
        assertEquals("COMMENT_NOT_FOUND", parseJson(secondDelete.bodyAsText())["code"]!!.jsonPrimitive.content)
    }

    @Test
    fun `author can delete own comment and get excludes it`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }
        val elenaToken = client.login("elena@example.com")

        val postResp = client.post("/api/channels/ch_bound/posts/post_1/comments") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"author delete me"}""")
        }
        assertEquals(HttpStatusCode.Created, postResp.status)
        val commentId = parseJson(postResp.bodyAsText())["commentId"]!!.jsonPrimitive.content

        val deleteResp = client.delete("/api/channels/ch_bound/posts/post_1/comments/$commentId") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
        }
        assertEquals(HttpStatusCode.OK, deleteResp.status)
        val deleteBody = parseJson(deleteResp.bodyAsText())
        assertTrue(deleteBody["ok"]!!.jsonPrimitive.boolean)
        assertEquals(commentId, deleteBody["commentId"]!!.jsonPrimitive.content)
        assertTrue(deleteBody["deleted"]!!.jsonPrimitive.boolean)

        val getResp = client.get("/api/channels/ch_bound/posts/post_1/comments") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
        }
        assertEquals(HttpStatusCode.OK, getResp.status)
        assertEquals(0, parseJson(getResp.bodyAsText())["comments"]!!.jsonArray.size)
    }

    @Test
    fun `channel owner can delete another users comment`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }
        val elenaToken = client.login("elena@example.com")
        val aliceToken = client.login("alice@example.com")

        val postResp = client.post("/api/channels/ch_bound/posts/post_1/comments") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"owner will delete"}""")
        }
        assertEquals(HttpStatusCode.Created, postResp.status)
        val commentId = parseJson(postResp.bodyAsText())["commentId"]!!.jsonPrimitive.content

        val deleteResp = client.delete("/api/channels/ch_bound/posts/post_1/comments/$commentId") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.OK, deleteResp.status)
        val deleteBody = parseJson(deleteResp.bodyAsText())
        assertTrue(deleteBody["ok"]!!.jsonPrimitive.boolean)
        assertEquals(commentId, deleteBody["commentId"]!!.jsonPrimitive.content)
        assertTrue(deleteBody["deleted"]!!.jsonPrimitive.boolean)

        val getResp = client.get("/api/channels/ch_bound/posts/post_1/comments") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.OK, getResp.status)
        assertEquals(0, parseJson(getResp.bodyAsText())["comments"]!!.jsonArray.size)
    }

    @Test
    fun `discussion group admin can delete another users comment`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
            transaction {
                ChatParticipants.insert {
                    it[chatId] = "grp_disc"
                    it[userId] = "u6"
                    it[role] = "ADMIN"
                    it[joinedAt] = System.currentTimeMillis()
                }
            }
        }
        val elenaToken = client.login("elena@example.com")
        val arthurToken = client.login("arthur@example.com")

        val postResp = client.post("/api/channels/ch_bound/posts/post_1/comments") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"group admin will delete"}""")
        }
        assertEquals(HttpStatusCode.Created, postResp.status)
        val commentId = parseJson(postResp.bodyAsText())["commentId"]!!.jsonPrimitive.content

        val deleteResp = client.delete("/api/channels/ch_bound/posts/post_1/comments/$commentId") {
            header(HttpHeaders.Authorization, "Bearer $arthurToken")
        }
        assertEquals(HttpStatusCode.OK, deleteResp.status)
        assertTrue(parseJson(deleteResp.bodyAsText())["deleted"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun `regular discussion group member cannot delete another users comment`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
            transaction {
                ChatParticipants.insert {
                    it[chatId] = "grp_disc"
                    it[userId] = "u5"
                    it[role] = "MEMBER"
                    it[joinedAt] = System.currentTimeMillis()
                }
            }
        }
        val elenaToken = client.login("elena@example.com")
        val sarahToken = client.login("sarah@example.com")

        val postResp = client.post("/api/channels/ch_bound/posts/post_1/comments") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"protected comment"}""")
        }
        assertEquals(HttpStatusCode.Created, postResp.status)
        val commentId = parseJson(postResp.bodyAsText())["commentId"]!!.jsonPrimitive.content

        val deleteResp = client.delete("/api/channels/ch_bound/posts/post_1/comments/$commentId") {
            header(HttpHeaders.Authorization, "Bearer $sarahToken")
        }
        assertEquals(HttpStatusCode.Forbidden, deleteResp.status)
        assertEquals("COMMENT_DELETE_FORBIDDEN", parseJson(deleteResp.bodyAsText())["code"]!!.jsonPrimitive.content)

        val getResp = client.get("/api/channels/ch_bound/posts/post_1/comments") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
        }
        assertEquals(HttpStatusCode.OK, getResp.status)
        assertEquals(1, parseJson(getResp.bodyAsText())["comments"]!!.jsonArray.size)
    }

    @Test
    fun `editing comment with empty or oversized text returns 400 INVALID_COMMENT`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }
        val elenaToken = client.login("elena@example.com")

        val postResp = client.post("/api/channels/ch_bound/posts/post_1/comments") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"keep me"}""")
        }
        assertEquals(HttpStatusCode.Created, postResp.status)
        val commentId = parseJson(postResp.bodyAsText())["commentId"]!!.jsonPrimitive.content

        val emptyResp = client.put("/api/channels/ch_bound/posts/post_1/comments/$commentId") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"   \t\n  "}""")
        }
        assertEquals(HttpStatusCode.BadRequest, emptyResp.status)
        assertEquals("INVALID_COMMENT", parseJson(emptyResp.bodyAsText())["code"]!!.jsonPrimitive.content)

        val tooLong = "b".repeat(2001)
        val tooLongResp = client.put("/api/channels/ch_bound/posts/post_1/comments/$commentId") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"$tooLong"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, tooLongResp.status)
        assertEquals("INVALID_COMMENT", parseJson(tooLongResp.bodyAsText())["code"]!!.jsonPrimitive.content)

        val getResp = client.get("/api/channels/ch_bound/posts/post_1/comments") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
        }
        assertEquals("keep me", parseJson(getResp.bodyAsText())["comments"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun `edit and delete return 404 COMMENT_NOT_FOUND for wrong post or missing comment`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
            transaction {
                val now = System.currentTimeMillis()
                MessagingV2Messages.insert {
                    it[id] = "post_2"
                    it[conversationId] = "ch_bound"
                    it[senderUserId] = "u2"
                    it[senderDeviceId] = 1
                    it[kind] = "E2EE"
                    it[recordClass] = MessagingV2RecordClass.MESSAGE
                    it[clientTimestamp] = now
                    it[serverTimestamp] = now
                    it[requestDigest] = "digest_post_2"
                }
            }
        }
        val elenaToken = client.login("elena@example.com")

        val postResp = client.post("/api/channels/ch_bound/posts/post_1/comments") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"belongs to post_1"}""")
        }
        assertEquals(HttpStatusCode.Created, postResp.status)
        val commentId = parseJson(postResp.bodyAsText())["commentId"]!!.jsonPrimitive.content

        for ((postId, cid) in listOf("post_2" to commentId, "post_1" to "cmt_nonexistent")) {
            val editResp = client.put("/api/channels/ch_bound/posts/$postId/comments/$cid") {
                header(HttpHeaders.Authorization, "Bearer $elenaToken")
                contentType(ContentType.Application.Json)
                setBody("""{"text":"nope"}""")
            }
            assertEquals(HttpStatusCode.NotFound, editResp.status)
            assertEquals("COMMENT_NOT_FOUND", parseJson(editResp.bodyAsText())["code"]!!.jsonPrimitive.content)

            val deleteResp = client.delete("/api/channels/ch_bound/posts/$postId/comments/$cid") {
                header(HttpHeaders.Authorization, "Bearer $elenaToken")
            }
            assertEquals(HttpStatusCode.NotFound, deleteResp.status)
            assertEquals("COMMENT_NOT_FOUND", parseJson(deleteResp.bodyAsText())["code"]!!.jsonPrimitive.content)
        }
    }

    @Test
    fun `editing and deleting comments are rate limited at 30 per minute per user`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }
        val elenaToken = client.login("elena@example.com")

        repeat(30) { idx ->
            val resp = client.put("/api/channels/ch_bound/posts/post_1/comments/cmt_missing_$idx") {
                header(HttpHeaders.Authorization, "Bearer $elenaToken")
                contentType(ContentType.Application.Json)
                setBody("""{"text":"edit-$idx"}""")
            }
            assertEquals(HttpStatusCode.NotFound, resp.status, "edit request #$idx should pass rate limit")
        }
        val editLimited = client.put("/api/channels/ch_bound/posts/post_1/comments/cmt_missing_over") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"edit-overflow"}""")
        }
        assertEquals(HttpStatusCode.TooManyRequests, editLimited.status)
        assertEquals("RATE_LIMITED", parseJson(editLimited.bodyAsText())["code"]!!.jsonPrimitive.content)

        repeat(30) { idx ->
            val resp = client.delete("/api/channels/ch_bound/posts/post_1/comments/cmt_missing_$idx") {
                header(HttpHeaders.Authorization, "Bearer $elenaToken")
            }
            assertEquals(HttpStatusCode.NotFound, resp.status, "delete request #$idx should pass rate limit")
        }
        val deleteLimited = client.delete("/api/channels/ch_bound/posts/post_1/comments/cmt_missing_over") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
        }
        assertEquals(HttpStatusCode.TooManyRequests, deleteLimited.status)
        assertEquals("RATE_LIMITED", parseJson(deleteLimited.bodyAsText())["code"]!!.jsonPrimitive.content)
    }


    /**
     * `@提及` 只通知**能读到这条评论的人**＝绑定讨论群的成员（B7 收尾后的安全边界）。
     *
     * 判据为什么是讨论群而不是频道订阅者：评论读权限就定义在讨论群上（`validateAccessInTx`）。
     * 用订阅者会**两头错**——漏掉"在讨论群但没订阅频道"的合法读者，又把评论 id 推给
     * "订阅了频道但不在讨论群"的人（他们根本打不开这条评论）。
     *
     * 本用例：作者 elena(u4, 讨论群成员) 同时 @ 讨论群成员 sarah(u5) 与非讨论群成员 bob(u3)，
     * 断言**只有 sarah 收到事件**。
     */
    @Test
    fun `mention notifies discussion group members only`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
            transaction {
                // sarah(u5) 加入讨论群但**不是频道管理员**，因此只会因"被 @"收到通知
                ChatParticipants.insert {
                    it[chatId] = "grp_disc"
                    it[userId] = "u5"
                    it[role] = "MEMBER"
                    it[joinedAt] = System.currentTimeMillis()
                }
                Users.update({ Users.id eq "u5" }) { it[username] = "sarahj" }
                // bob(u3) 是频道成员但**不在讨论群**——读不到评论，不该收到通知
                Users.update({ Users.id eq "u3" }) { it[username] = "bobsmith" }
            }
        }
        val elenaToken = client.login("elena@example.com")
        val resp = client.post("/api/channels/ch_bound/posts/post_1/comments") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"cc @sarahj and @bobsmith"}""")
        }
        assertEquals(HttpStatusCode.Created, resp.status, resp.bodyAsText())
        val commentId = parseJson(resp.bodyAsText())["commentId"]!!.jsonPrimitive.content

        val sync = com.maodouchat.server.repository.UserSyncRepository()
        val memberEvents = sync.eventsSince("u5", 1, 0L, 200).events.filter { it.kind == "CHANNEL_COMMENT" }
        assertTrue(
            memberEvents.any { it.payloadRef == commentId },
            "讨论群成员被 @ 时必须收到通知",
        )
        val outsiderEvents = sync.eventsSince("u3", 1, 0L, 200).events.filter { it.kind == "CHANNEL_COMMENT" }
        assertTrue(
            outsiderEvents.none { it.payloadRef == commentId },
            "**读不到这条评论的人不得收到通知**——否则任何人都能把事件写进别人的同步流",
        )
    }


    /**
     * `canDelete` 必须与 `deleteComment` 的权限判定**同源**。
     *
     * 早先这里只取「频道管理员」，而服务端放行条件还包含「讨论群管理员」——
     * 于是讨论群管理员能删成功、界面却不显示按钮（反向不一致，比 403 更难发现）。
     *
     * 本用例：alice(u2) 是频道与讨论群的 OWNER（两者都是），
     * 用列表接口验证她对**别人的评论**也能拿到 `canDelete=true`。
     */
    @Test
    fun `list canDelete agrees with delete permission for discussion group admins`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }
        val elenaToken = client.login("elena@example.com")
        val created = client.post("/api/channels/ch_bound/posts/post_1/comments") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
            contentType(ContentType.Application.Json)
            setBody("""{"text":"elena's own comment"}""")
        }
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        val commentId = parseJson(created.bodyAsText())["commentId"]!!.jsonPrimitive.content

        // alice(u2) 是讨论群 OWNER：应看到 canDelete=true（即便评论不是她写的）
        val aliceToken = client.login("alice@example.com")
        val aliceList = client.get("/api/channels/ch_bound/posts/post_1/comments?limit=10") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.OK, aliceList.status, aliceList.bodyAsText())
        val aliceItem = parseJson(aliceList.bodyAsText())["comments"]!!.jsonArray
            .map { it.jsonObject }
            .first { it["id"]!!.jsonPrimitive.content == commentId }
        assertTrue(
            aliceItem["canDelete"]!!.jsonPrimitive.boolean,
            "讨论群 OWNER 对他人评论应可删（与 deleteComment 判定同源）",
        )

        // 作者本人也可删
        val authorList = client.get("/api/channels/ch_bound/posts/post_1/comments?limit=10") {
            header(HttpHeaders.Authorization, "Bearer $elenaToken")
        }
        val authorItem = parseJson(authorList.bodyAsText())["comments"]!!.jsonArray
            .map { it.jsonObject }
            .first { it["id"]!!.jsonPrimitive.content == commentId }
        assertTrue(authorItem["canDelete"]!!.jsonPrimitive.boolean, "作者本人必可删")
    }

    private companion object {
        val counter = AtomicInteger()
    }
}

private object ChannelPostCommentTestAiGateway : AiGateway {
    override val model: String = "test-model"


}
