package com.maodouchat.server

import com.maodouchat.server.db.BlockedUsers
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.SystemSettings
import com.maodouchat.server.db.Users
import com.maodouchat.server.model.ChatType
import com.maodouchat.server.plugins.MAX_CHANNEL_SUBSCRIBERS
import com.maodouchat.server.service.RuntimeConfigService
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.batchInsert
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PublicChannelRouteTest : ServerAuthzMatrixSupport() {

    private suspend fun seedChannel(
        username: String?,
        name: String = "Maodou News",
        description: String? = "Official announcements",
        avatar: String? = "https://cdn.example.com/ch.png",
        lastMessage: String = "secret internal preview",
        inviteToken: String = "inv_${java.util.UUID.randomUUID().toString().replace("-", "")}",
        creatorId: String = "u1",
    ): String {
        val chatId = seedGroup(emptyList(), creatorId = creatorId, name = name, chatType = ChatType.CHANNEL)
        transaction {
            Chats.update({ Chats.id eq chatId }) {
                it[channelUsername] = username
                it[groupAnnouncement] = description
                it[groupAvatar] = avatar
                it[Chats.lastMessage] = lastMessage
                it[groupInviteToken] = inviteToken
            }
        }
        return chatId
    }

    @Test
    fun `public channel discovery returns metadata only and enforces 400 and 404`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        val channelId = seedChannel("maodou_news", inviteToken = "a".repeat(40))
        val groupId = seedGroup(listOf("u2"), name = "Private Group", chatType = ChatType.GROUP)
        transaction {
            Chats.update({ Chats.id eq groupId }) {
                it[channelUsername] = "not_a_channel"
            }
        }

        val okResp = client.get("/api/public/channel/@Maodou_News")
        assertEquals(HttpStatusCode.OK, okResp.status, okResp.bodyAsText())
        val raw = okResp.bodyAsText()
        assertFalse(raw.contains("lastMessage"), "公开元数据不得泄露 lastMessage: $raw")
        assertFalse(raw.contains("participants"), "公开元数据不得泄露 participants: $raw")
        assertFalse(raw.contains("inviteToken"), "公开元数据不得泄露 inviteToken: $raw")
        assertFalse(raw.contains("groupInviteToken"), "公开元数据不得泄露 groupInviteToken: $raw")
        assertFalse(raw.contains("secret internal preview"), raw)
        assertFalse(raw.contains("a".repeat(40)), raw)

        val root = bodyJson(raw)
        assertEquals(true, root["ok"]?.jsonPrimitive?.boolean)
        val channel = root["channel"]!!.jsonObject
        assertEquals(channelId, channel.string("id"))
        assertEquals("maodou_news", channel.string("username"))
        assertEquals("Maodou News", channel.string("name"))
        assertEquals("Official announcements", channel.string("description"))
        assertEquals("https://cdn.example.com/ch.png", channel.string("avatar"))
        assertEquals(1, channel["subscriberCount"]?.jsonPrimitive?.int)
        assertEquals(true, channel["isEncrypted"]?.jsonPrimitive?.boolean)

        assertEquals(HttpStatusCode.NotFound, client.get("/api/public/channel/does_not_exist").status)
        assertEquals(HttpStatusCode.NotFound, client.get("/api/public/channel/not_a_channel").status)
        assertEquals(HttpStatusCode.BadRequest, client.get("/api/public/channel/ab").status)
        assertEquals(HttpStatusCode.BadRequest, client.get("/api/public/channel/bad!name").status)
    }

    @Test
    fun `public channel discovery enforces 60 per minute rate limit`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        seedChannel("rate_test_ch")
        repeat(60) { index ->
            val resp = client.get("/api/public/channel/rate_test_ch")
            assertEquals(HttpStatusCode.OK, resp.status, "第 ${index + 1} 次请求应放行")
        }
        val limited = client.get("/api/public/channel/rate_test_ch")
        assertEquals(HttpStatusCode.TooManyRequests, limited.status, limited.bodyAsText())
    }

    @Test
    fun `channel join covers auth 404 success revision bump idempotency blocked 403 and limit 409`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        val alice = client.login("alice@example.com")
        val bob = client.login("bob@example.com")

        // 未登录 401
        assertEquals(HttpStatusCode.Unauthorized, client.post("/api/channels/join_demo/join").status)
        // 不存在 404
        assertEquals(HttpStatusCode.NotFound, client.postJson("/api/channels/join_missing/join", alice, "{}").status)

        val channelId = seedChannel("join_demo")
        val revisionBefore = transaction {
            Chats.selectAll().where { Chats.id eq channelId }.single()[Chats.memberRevision]
        }

        // 成功订阅：memberRevision + 1，返回 ChatResponse
        val joinResp = client.postJson("/api/channels/@Join_Demo/join", alice, "{}")
        assertEquals(HttpStatusCode.OK, joinResp.status, joinResp.bodyAsText())
        val joinedJson = bodyJson(joinResp.bodyAsText())
        assertEquals(channelId, joinedJson.string("id"))
        assertEquals(revisionBefore + 1, joinedJson["memberRevision"]?.jsonPrimitive?.long)

        // 幂等重入：不重复 +1
        val rejoinResp = client.postJson("/api/channels/join_demo/join", alice, "{}")
        assertEquals(HttpStatusCode.OK, rejoinResp.status, rejoinResp.bodyAsText())
        assertEquals(revisionBefore + 1, bodyJson(rejoinResp.bodyAsText())["memberRevision"]?.jsonPrimitive?.long)

        // 屏蔽拦截 403 CHANNEL_JOIN_BLOCKED
        transaction {
            BlockedUsers.insert {
                it[blockerId] = "u1"
                it[blockedId] = "u3"
            }
        }
        val blockedResp = client.postJson("/api/channels/join_demo/join", bob, "{}")
        assertEquals(HttpStatusCode.Forbidden, blockedResp.status, blockedResp.bodyAsText())
        assertEquals("CHANNEL_JOIN_BLOCKED", bodyJson(blockedResp.bodyAsText()).code())

        // 超限 409 CHANNEL_MEMBER_LIMIT_EXCEEDED
        val fullChannelId = seedChannel("full_channel")
        val existingCount = transaction {
            ChatParticipants.selectAll().where { ChatParticipants.chatId eq fullChannelId }.count().toInt()
        }
        val toAdd = MAX_CHANNEL_SUBSCRIBERS - existingCount
        transaction {
            val fillerIds = (1..toAdd).map { "filler_ch_$it" }
            Users.batchInsert(fillerIds, shouldReturnGeneratedValues = false) { uid ->
                this[Users.id] = uid
                this[Users.name] = uid
                this[Users.email] = "$uid@example.test"
                this[Users.passwordHash] = "x"
            }
            ChatParticipants.batchInsert(fillerIds, shouldReturnGeneratedValues = false) { uid ->
                this[ChatParticipants.chatId] = fullChannelId
                this[ChatParticipants.userId] = uid
                this[ChatParticipants.role] = "MEMBER"
                this[ChatParticipants.joinedAt] = 1L
            }
        }
        val limitResp = client.postJson("/api/channels/full_channel/join", alice, "{}")
        assertEquals(HttpStatusCode.Conflict, limitResp.status, limitResp.bodyAsText())
        assertEquals("CHANNEL_MEMBER_LIMIT_EXCEEDED", bodyJson(limitResp.bodyAsText()).code())
    }

    @Test
    fun `put channel username enforces permissions validation uniqueness discovery and clearing`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        val owner = client.login("alex@example.com")
        val member = client.login("bob@example.com")
        val channelId = seedChannel(null)
        val otherChannelId = seedChannel("taken_name")
        val groupId = seedGroup(listOf("u2"), name = "Normal Group", chatType = ChatType.GROUP)

        // 先让 bob 加入频道（MEMBER）
        transaction {
            ChatParticipants.insert {
                it[chatId] = channelId
                it[userId] = "u2"
                it[role] = "MEMBER"
                it[joinedAt] = 1L
            }
        }

        // 非 OWNER/ADMIN 403
        val forbiddenResp = client.putJson("/api/chats/$channelId/username", member, """{"username":"my_chan"}""")
        assertEquals(HttpStatusCode.Forbidden, forbiddenResp.status, forbiddenResp.bodyAsText())
        // 普通群 404
        val notChannelResp = client.putJson("/api/chats/$groupId/username", owner, """{"username":"group_chan"}""")
        assertEquals(HttpStatusCode.NotFound, notChannelResp.status, notChannelResp.bodyAsText())
        // 非法格式 400
        val badFormatResp = client.putJson("/api/chats/$channelId/username", owner, """{"username":"x"}""")
        assertEquals(HttpStatusCode.BadRequest, badFormatResp.status, badFormatResp.bodyAsText())
        // 重复冲突 409 CHANNEL_USERNAME_TAKEN
        val dupResp = client.putJson("/api/chats/$channelId/username", owner, """{"username":"taken_name"}""")
        assertEquals(HttpStatusCode.Conflict, dupResp.status, dupResp.bodyAsText())
        assertEquals("CHANNEL_USERNAME_TAKEN", bodyJson(dupResp.bodyAsText()).code())

        // 设置成功（规范化）后可被公开路由发现
        val okSet = client.putJson("/api/chats/$channelId/username", owner, """{"username":" @My_Public-Ch "}""")
        assertEquals(HttpStatusCode.OK, okSet.status, okSet.bodyAsText())
        assertEquals("my_public-ch", bodyJson(okSet.bodyAsText()).string("username"))
        val discoverResp = client.get("/api/public/channel/my_public-ch")
        assertEquals(HttpStatusCode.OK, discoverResp.status, discoverResp.bodyAsText())
        assertEquals(channelId, bodyJson(discoverResp.bodyAsText())["channel"]!!.jsonObject.string("id"))

        // 清空（null）后公开路由 404
        val clearResp = client.putJson("/api/chats/$channelId/username", owner, """{"username":null}""")
        assertEquals(HttpStatusCode.OK, clearResp.status, clearResp.bodyAsText())
        assertNull(bodyJson(clearResp.bodyAsText()).string("username"))
        assertEquals(HttpStatusCode.NotFound, client.get("/api/public/channel/my_public-ch").status)

        // 空串也可清空且不与 otherChannelId 冲突
        assertEquals(
            HttpStatusCode.OK,
            client.putJson("/api/chats/$otherChannelId/username", owner, """{"username":"   "}""").status,
        )
        assertEquals(HttpStatusCode.NotFound, client.get("/api/public/channel/taken_name").status)
        assertTrue(
            transaction {
                Chats.selectAll().where { Chats.id eq otherChannelId }.single()[Chats.channelUsername] == null
            }
        )
    }

    @Test
    fun `channel join enforces per-channel member_limit below global cap`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        val alice = client.login("alice@example.com")
        val bob = client.login("bob@example.com")
        val channelId = seedChannel("capped_channel")
        transaction {
            Chats.update({ Chats.id eq channelId }) {
                it[memberLimit] = 2
            }
        }

        // creator u1 已占用 1 席，alice u2 订阅后满员
        val firstJoin = client.postJson("/api/channels/capped_channel/join", alice, "{}")
        assertEquals(HttpStatusCode.OK, firstJoin.status, firstJoin.bodyAsText())

        // bob u3 再加入应按单频道 member_limit=2 返回 409
        val cappedResp = client.postJson("/api/channels/capped_channel/join", bob, "{}")
        assertEquals(HttpStatusCode.Conflict, cappedResp.status, cappedResp.bodyAsText())
        assertEquals("CHANNEL_MEMBER_LIMIT_EXCEEDED", bodyJson(cappedResp.bodyAsText()).code())
    }

    @Test
    fun `channel join rejects joiner who blocked existing member and ignores unrelated blocks`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        val alice = client.login("alice@example.com")
        val bob = client.login("bob@example.com")
        seedChannel("reverse_block_ch", creatorId = "u1")

        transaction {
            Users.insert {
                it[id] = "u_outsider_blk"
                it[name] = "Outsider"
                it[email] = "outsider_blk@example.test"
                it[passwordHash] = "x"
            }
            // alice 拉黑非频道成员，不应影响其加入频道
            BlockedUsers.insert {
                it[blockerId] = "u2"
                it[blockedId] = "u_outsider_blk"
            }
            // bob 拉黑频道内成员 u1（反向拉黑），应被拦截 403
            BlockedUsers.insert {
                it[blockerId] = "u3"
                it[blockedId] = "u1"
            }
        }

        val allowedResp = client.postJson("/api/channels/reverse_block_ch/join", alice, "{}")
        assertEquals(HttpStatusCode.OK, allowedResp.status, allowedResp.bodyAsText())

        val blockedResp = client.postJson("/api/channels/reverse_block_ch/join", bob, "{}")
        assertEquals(HttpStatusCode.Forbidden, blockedResp.status, blockedResp.bodyAsText())
        assertEquals("CHANNEL_JOIN_BLOCKED", bodyJson(blockedResp.bodyAsText()).code())
    }

    @Test
    fun `put channel username is idempotent and does not bump memberRevision when unchanged`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        val owner = client.login("alex@example.com")
        val channelId = seedChannel("same_name_ch")
        val revInitial = transaction {
            Chats.selectAll().where { Chats.id eq channelId }.single()[Chats.memberRevision]
        }

        val sameLower = client.putJson("/api/chats/$channelId/username", owner, """{"username":"same_name_ch"}""")
        assertEquals(HttpStatusCode.OK, sameLower.status, sameLower.bodyAsText())
        assertEquals("same_name_ch", bodyJson(sameLower.bodyAsText()).string("username"))
        assertEquals(
            revInitial,
            transaction { Chats.selectAll().where { Chats.id eq channelId }.single()[Chats.memberRevision] },
            "同名更新不得递增 memberRevision",
        )

        val sameNormalized = client.putJson("/api/chats/$channelId/username", owner, """{"username":" @Same_Name_CH "}""")
        assertEquals(HttpStatusCode.OK, sameNormalized.status, sameNormalized.bodyAsText())
        assertEquals("same_name_ch", bodyJson(sameNormalized.bodyAsText()).string("username"))
        assertEquals(
            revInitial,
            transaction { Chats.selectAll().where { Chats.id eq channelId }.single()[Chats.memberRevision] },
            "规范化后同名更新不得递增 memberRevision",
        )

        // 真正改动时 revision + 1
        val changed = client.putJson("/api/chats/$channelId/username", owner, """{"username":"new_name_ch"}""")
        assertEquals(HttpStatusCode.OK, changed.status, changed.bodyAsText())
        assertEquals(
            revInitial + 1,
            transaction { Chats.selectAll().where { Chats.id eq channelId }.single()[Chats.memberRevision] },
        )

        // 清空时 revision + 1；再次清空为 null / 空白串保持不变
        val cleared = client.putJson("/api/chats/$channelId/username", owner, """{"username":null}""")
        assertEquals(HttpStatusCode.OK, cleared.status, cleared.bodyAsText())
        val revCleared = transaction {
            Chats.selectAll().where { Chats.id eq channelId }.single()[Chats.memberRevision]
        }
        assertEquals(revInitial + 2, revCleared)

        val clearedAgain = client.putJson("/api/chats/$channelId/username", owner, """{"username":"   "}""")
        assertEquals(HttpStatusCode.OK, clearedAgain.status, clearedAgain.bodyAsText())
        assertEquals(
            revCleared,
            transaction { Chats.selectAll().where { Chats.id eq channelId }.single()[Chats.memberRevision] },
            "已为空时重复清空不得递增 memberRevision",
        )
    }

    @Test
    fun `put channel username returns 403 CHANNELS_DISABLED when channels are disabled`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        val owner = client.login("alex@example.com")
        val channelId = seedChannel("disabled_ch")
        try {
            transaction {
                SystemSettings.deleteWhere { SystemSettings.key eq RuntimeConfigService.KEY_CHANNELS_ENABLED }
                SystemSettings.insert {
                    it[key] = RuntimeConfigService.KEY_CHANNELS_ENABLED
                    it[value] = "false"
                    it[updatedAt] = System.currentTimeMillis()
                    it[updatedBy] = "test"
                }
            }
            RuntimeConfigService.invalidate()
            val resp = client.putJson("/api/chats/$channelId/username", owner, """{"username":"renamed_ch"}""")
            assertEquals(HttpStatusCode.Forbidden, resp.status, resp.bodyAsText())
            assertEquals("CHANNELS_DISABLED", bodyJson(resp.bodyAsText()).code())
            assertEquals(
                "disabled_ch",
                transaction { Chats.selectAll().where { Chats.id eq channelId }.single()[Chats.channelUsername] },
            )
        } finally {
            transaction {
                SystemSettings.deleteWhere { SystemSettings.key eq RuntimeConfigService.KEY_CHANNELS_ENABLED }
            }
            RuntimeConfigService.invalidate()
        }
    }
}
