package com.maodouchat.server

import com.maodouchat.server.config.AdminAccess
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.ModerationAuditLog
import com.maodouchat.server.db.SystemSettings
import com.maodouchat.server.db.Users
import com.maodouchat.server.model.ChatType
import com.maodouchat.server.repository.channelGovernanceKey
import com.maodouchat.server.service.CacheService
import com.maodouchat.server.service.RuntimeConfigService
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PublicChannelDirectoryGovernanceRouteTest : ServerAuthzMatrixSupport() {

    private suspend fun seedChannel(
        username: String?,
        name: String = "Maodou Channel",
        description: String? = "Public channel description",
        avatar: String? = "https://cdn.example.com/ch.png",
        lastMessage: String = "secret internal preview",
        inviteToken: String = "inv_${java.util.UUID.randomUUID().toString().replace("-", "")}",
        creatorId: String = "u1",
        extraMembers: List<String> = emptyList(),
    ): String {
        val chatId = seedGroup(extraMembers, creatorId = creatorId, name = name, chatType = ChatType.CHANNEL)
        transaction {
            Chats.update({ Chats.id eq chatId }) {
                it[channelUsername] = username
                it[groupAnnouncement] = description
                it[groupAvatar] = avatar
                it[Chats.lastMessage] = lastMessage
                it[groupInviteToken] = inviteToken
            }
        }
        CacheService.invalidatePublicChannelsIfActive()
        return chatId
    }

    private suspend fun io.ktor.client.HttpClient.adminToken(): String {
        val userToken = login("alex@example.com")
        val session = post("/api/admin/session") {
            header(HttpHeaders.Authorization, bearer(userToken))
            contentType(ContentType.Application.Json)
            setBody("""{"password":"password123"}""")
        }
        assertEquals(HttpStatusCode.OK, session.status, session.bodyAsText())
        return bodyJson(session.bodyAsText()).string("token")!!
    }

    private fun setSetting(key: String, value: String?) {
        transaction {
            SystemSettings.deleteWhere { SystemSettings.key eq key }
            if (value != null) {
                SystemSettings.insert {
                    it[SystemSettings.key] = key
                    it[SystemSettings.value] = value
                    it[updatedAt] = System.currentTimeMillis()
                    it[updatedBy] = "test"
                }
            }
        }
        RuntimeConfigService.invalidate()
    }

    @Test
    fun `directory filters sorts paginates escapes wildcards and leaks no private fields`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        seedChannel(
            username = "zeta_news",
            name = "Zeta News",
            description = "100% real_time alerts",
            extraMembers = listOf("u2", "u3"),
            inviteToken = "secret_invite_zeta_12345678901234567890",
        )
        seedChannel(
            username = "alpha_dev",
            name = "Alpha Dev",
            description = "Release updates",
            extraMembers = listOf("u2"),
        )
        seedChannel(username = null, name = "Private No Handle")
        val normalGroup = seedGroup(listOf("u2"), name = "Normal Group", chatType = ChatType.GROUP)
        transaction {
            Chats.update({ Chats.id eq normalGroup }) {
                it[channelUsername] = "fake_group_channel"
            }
        }

        val listResp = client.get("/api/public/channels?sort=popular&limit=1&offset=0")
        assertEquals(HttpStatusCode.OK, listResp.status, listResp.bodyAsText())
        val raw = listResp.bodyAsText()
        assertFalse(raw.contains("lastMessage"), raw)
        assertFalse(raw.contains("secret internal preview"), raw)
        assertFalse(raw.contains("inviteToken"), raw)
        assertFalse(raw.contains("secret_invite_zeta"), raw)
        assertFalse(raw.contains("participants"), raw)
        assertFalse(raw.contains("alex@example.com"), raw)
        assertFalse(raw.contains("fake_group_channel"), raw)
        assertFalse(raw.contains("Private No Handle"), raw)

        val etag = listResp.headers[HttpHeaders.ETag]
        assertNotNull(etag)
        assertEquals("public, max-age=30", listResp.headers[HttpHeaders.CacheControl])
        val notModified = client.get("/api/public/channels?sort=popular&limit=1&offset=0") {
            header(HttpHeaders.IfNoneMatch, etag)
        }
        assertEquals(HttpStatusCode.NotModified, notModified.status)

        val root = bodyJson(raw)
        assertEquals(true, root["ok"]?.jsonPrimitive?.boolean)
        assertEquals(2, root["total"]?.jsonPrimitive?.int)
        assertEquals(1, root["channels"]!!.jsonArray.size)
        assertEquals("zeta_news", root["channels"]!!.jsonArray[0].jsonObject.string("username"))

        val byName = bodyJson(client.get("/api/public/channels?sort=name").bodyAsText())
        assertEquals(
            listOf("alpha_dev", "zeta_news"),
            byName["channels"]!!.jsonArray.map { it.jsonObject.string("username") },
        )

        // LIKE 通配符必须按字面量匹配
        val literalPercent = bodyJson(client.get("/api/public/channels?q=100%25").bodyAsText())
        assertEquals(listOf("zeta_news"), literalPercent["channels"]!!.jsonArray.map { it.jsonObject.string("username") })
        val literalUnderscore = bodyJson(client.get("/api/public/channels?q=real_time").bodyAsText())
        assertEquals(listOf("zeta_news"), literalUnderscore["channels"]!!.jsonArray.map { it.jsonObject.string("username") })
        val pureWildcard = bodyJson(client.get("/api/public/channels?q=%25").bodyAsText())
        assertEquals(listOf("zeta_news"), pureWildcard["channels"]!!.jsonArray.map { it.jsonObject.string("username") })

        // 非法排序与控制字符返回 400
        assertEquals(HttpStatusCode.BadRequest, client.get("/api/public/channels?sort=bogus").status)
        assertEquals(HttpStatusCode.BadRequest, client.get("/api/public/channels?q=bad%00query").status)

        // HTML 目录页与 ETag
        val htmlResp = client.get("/channels")
        assertEquals(HttpStatusCode.OK, htmlResp.status, htmlResp.bodyAsText())
        val html = htmlResp.bodyAsText()
        assertTrue(html.contains("state-list"), html)
        assertTrue(html.contains("/ch/zeta_news"), html)
        assertTrue(html.contains("/ch/alpha_dev"), html)
        assertEquals("public, max-age=60", htmlResp.headers[HttpHeaders.CacheControl])
        val htmlEtag = htmlResp.headers[HttpHeaders.ETag]
        assertNotNull(htmlEtag)
        assertEquals(
            HttpStatusCode.NotModified,
            client.get("/channels") { header(HttpHeaders.IfNoneMatch, htmlEtag) }.status,
        )
        val searchHtml = client.get("/channels?q=zeta")
        assertEquals("noindex, follow", searchHtml.headers["X-Robots-Tag"])
        assertTrue(searchHtml.bodyAsText().contains("""content="noindex, follow""""), searchHtml.bodyAsText())
    }

    @Test
    fun `governance hide ban rename evasion restore audit and settings isolation`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        AdminAccess.grantAdmin("u1")
        try {
            val admin = client.adminToken()
            val owner = client.login("alex@example.com")
            val alice = client.login("alice@example.com")
            val channelId = seedChannel("gov_news", name = "Gov <News>", description = "Official \"feed\"")
            val groupId = seedGroup(listOf("u2"), name = "Non Channel Group", chatType = ChatType.GROUP)

            // 未登录 401，普通用户 401
            assertEquals(HttpStatusCode.Unauthorized, client.get("/api/admin/channels").status)
            assertEquals(HttpStatusCode.Unauthorized, client.getAuth("/api/admin/channels", alice).status)
            // 非频道或非法状态
            assertEquals(
                HttpStatusCode.NotFound,
                client.putJson("/api/admin/channels/$groupId/governance", admin, """{"state":"BANNED"}""").status,
            )
            val invalidState = client.putJson(
                "/api/admin/channels/$channelId/governance",
                admin,
                """{"state":"UNKNOWN"}""",
            )
            assertEquals(HttpStatusCode.BadRequest, invalidState.status)
            assertEquals("INVALID_VISIBILITY_STATE", bodyJson(invalidState.bodyAsText()).string("code"))

            // 预热缓存
            val previewWarm = client.get("/ch/gov_news")
            assertEquals(HttpStatusCode.OK, previewWarm.status, previewWarm.bodyAsText())
            assertTrue(previewWarm.bodyAsText().contains("Gov &lt;News&gt;"), previewWarm.bodyAsText())
            assertTrue(previewWarm.bodyAsText().contains("""content="index, follow""""), previewWarm.bodyAsText())
            assertEquals(1, bodyJson(client.get("/api/public/channels").bodyAsText())["total"]?.jsonPrimitive?.int)

            // HIDDEN：目录隐藏，直链可访问但 noindex + private, no-cache，且不泄露治理原因
            val hideResp = client.putJson(
                "/api/admin/channels/$channelId/governance",
                admin,
                """{"state":"HIDDEN","reason":"internal-review-note"}""",
            )
            assertEquals(HttpStatusCode.OK, hideResp.status, hideResp.bodyAsText())
            assertEquals(0, bodyJson(client.get("/api/public/channels").bodyAsText())["total"]?.jsonPrimitive?.int)
            assertFalse(client.get("/channels").bodyAsText().contains("/ch/gov_news"))
            val hiddenApi = client.get("/api/public/channel/gov_news")
            assertEquals(HttpStatusCode.OK, hiddenApi.status, hiddenApi.bodyAsText())
            assertEquals("private, no-cache", hiddenApi.headers[HttpHeaders.CacheControl])
            assertEquals("noindex, nofollow", hiddenApi.headers["X-Robots-Tag"])
            assertFalse(hiddenApi.bodyAsText().contains("internal-review-note"))
            val hiddenHtml = client.get("/ch/gov_news")
            assertEquals(HttpStatusCode.OK, hiddenHtml.status, hiddenHtml.bodyAsText())
            assertEquals("private, no-cache", hiddenHtml.headers[HttpHeaders.CacheControl])
            assertEquals("noindex, nofollow", hiddenHtml.headers["X-Robots-Tag"])
            assertTrue(hiddenHtml.bodyAsText().contains("""content="noindex, nofollow""""), hiddenHtml.bodyAsText())
            assertFalse(hiddenHtml.bodyAsText().contains("internal-review-note"))
            assertEquals(HttpStatusCode.OK, client.postJson("/api/channels/gov_news/join", alice, "{}").status)

            // GET /api/admin/settings 不得暴露 chgov:* 内部治理键
            val settingsJson = client.getAuth("/api/admin/settings", admin).bodyAsText()
            assertFalse(settingsJson.contains("chgov:"), settingsJson)

            // BANNED：目录、公开元数据、HTML 预览、WebFinger/AP、join 全部拦截
            val banResp = client.putJson(
                "/api/admin/channels/$channelId/governance",
                admin,
                """{"state":"BANNED","reason":"spam"}""",
            )
            assertEquals(HttpStatusCode.OK, banResp.status, banResp.bodyAsText())
            assertEquals(HttpStatusCode.NotFound, client.get("/api/public/channel/gov_news").status)
            val bannedHtml = client.get("/ch/gov_news")
            assertEquals(HttpStatusCode.NotFound, bannedHtml.status)
            assertEquals("no-store", bannedHtml.headers[HttpHeaders.CacheControl])
            assertEquals("noindex, nofollow", bannedHtml.headers["X-Robots-Tag"])
            assertEquals(HttpStatusCode.NotFound, client.get("/.well-known/webfinger?resource=acct:gov_news@example.com").status)
            assertEquals(HttpStatusCode.NotFound, client.get("/ap/channels/gov_news").status)
            assertEquals(HttpStatusCode.NotFound, client.postJson("/api/channels/gov_news/join", alice, "{}").status)

            // 改名不可绕过封禁（按 chatId 治理）
            val renameResp = client.putJson("/api/chats/$channelId/username", owner, """{"username":"gov_renamed"}""")
            assertEquals(HttpStatusCode.OK, renameResp.status, renameResp.bodyAsText())
            assertEquals(HttpStatusCode.NotFound, client.get("/api/public/channel/gov_renamed").status)
            assertEquals(HttpStatusCode.NotFound, client.get("/ch/gov_renamed").status)
            assertEquals(0, bodyJson(client.get("/api/public/channels").bodyAsText())["total"]?.jsonPrimitive?.int)

            // 管理列表筛选可见 BANNED 状态与原因
            val adminList = bodyJson(client.getAuth("/api/admin/channels?state=BANNED&publicOnly=true", admin).bodyAsText())
            assertEquals(1, adminList["total"]?.jsonPrimitive?.int)
            val item = adminList["channels"]!!.jsonArray[0].jsonObject
            assertEquals("gov_renamed", item.string("username"))
            assertEquals("BANNED", item.string("visibility"))
            assertEquals("spam", item.string("reason"))
            assertEquals(false, item["effectivePublic"]?.jsonPrimitive?.boolean)

            // 恢复 PUBLIC：清除 SystemSettings 行并立即恢复可见
            val restoreResp = client.putJson(
                "/api/admin/channels/$channelId/governance",
                admin,
                """{"state":"PUBLIC"}""",
            )
            assertEquals(HttpStatusCode.OK, restoreResp.status, restoreResp.bodyAsText())
            assertNull(transaction {
                SystemSettings.selectAll().where { SystemSettings.key eq channelGovernanceKey(channelId) }.firstOrNull()
            })
            assertEquals(HttpStatusCode.OK, client.get("/api/public/channel/gov_renamed").status)
            assertEquals(HttpStatusCode.OK, client.get("/ch/gov_renamed").status)
            assertEquals(1, bodyJson(client.get("/api/public/channels").bodyAsText())["total"]?.jsonPrimitive?.int)

            // 审计日志完整记录
            val auditCount = transaction {
                ModerationAuditLog.selectAll()
                    .where { ModerationAuditLog.action eq "CHANNEL_GOV_UPDATED" }
                    .count()
            }
            assertEquals(3L, auditCount)

            // 封禁后解散频道，清理孤儿治理记录
            client.putJson("/api/admin/channels/$channelId/governance", admin, """{"state":"BANNED","reason":"cleanup"}""")
            val dissolve = client.deleteAuth("/api/admin/chats/$channelId", admin)
            assertEquals(HttpStatusCode.OK, dissolve.status, dissolve.bodyAsText())
            assertNull(transaction {
                SystemSettings.selectAll().where { SystemSettings.key eq channelGovernanceKey(channelId) }.firstOrNull()
            })
        } finally {
            AdminAccess.revokeAdmin("u1")
        }
    }

    @Test
    fun `owner suspension and runtime flags close public surface immediately`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        AdminAccess.grantAdmin("u1")
        try {
            val admin = client.adminToken()
            seedChannel("owner_ch", creatorId = "u2")
            assertEquals(HttpStatusCode.OK, client.get("/api/public/channel/owner_ch").status)
            assertEquals(HttpStatusCode.OK, client.get("/ch/owner_ch").status)

            // 停权频道主立即下线公开目录/元数据/预览/AP/订阅
            val future = System.currentTimeMillis() + 86_400_000L
            val suspendResp = client.putJson(
                "/api/admin/users/u2/status",
                admin,
                """{"bannedUntil":$future,"reasonCode":"spam","note":"test"}""",
            )
            assertEquals(HttpStatusCode.OK, suspendResp.status, suspendResp.bodyAsText())
            assertEquals(HttpStatusCode.NotFound, client.get("/api/public/channel/owner_ch").status)
            assertEquals(HttpStatusCode.NotFound, client.get("/ch/owner_ch").status)
            assertEquals(0, bodyJson(client.get("/api/public/channels").bodyAsText())["total"]?.jsonPrimitive?.int)
            assertEquals(HttpStatusCode.NotFound, client.get("/.well-known/webfinger?resource=acct:owner_ch@example.com").status)
            assertEquals(HttpStatusCode.NotFound, client.postJson("/api/channels/owner_ch/join", client.login("bob@example.com"), "{}").status)

            val suspendedAdmin = bodyJson(client.getAuth("/api/admin/channels?state=OWNER_SUSPENDED", admin).bodyAsText())
            assertEquals(1, suspendedAdmin["total"]?.jsonPrimitive?.int)
            assertEquals(true, suspendedAdmin["channels"]!!.jsonArray[0].jsonObject["ownerSuspended"]?.jsonPrimitive?.boolean)

            // 解封立即恢复
            val unsuspendResp = client.putJson("/api/admin/users/u2/status", admin, """{"bannedUntil":0}""")
            assertEquals(HttpStatusCode.OK, unsuspendResp.status, unsuspendResp.bodyAsText())
            assertEquals(HttpStatusCode.OK, client.get("/api/public/channel/owner_ch").status)
            assertEquals(1, bodyJson(client.get("/api/public/channels").bodyAsText())["total"]?.jsonPrimitive?.int)

            // 关闭目录总开关：目录 403，直链仍可打开
            setSetting(RuntimeConfigService.KEY_CHANNEL_DIRECTORY_ENABLED, "false")
            val dirOff = client.get("/api/public/channels")
            assertEquals(HttpStatusCode.Forbidden, dirOff.status)
            assertEquals("CHANNEL_DIRECTORY_DISABLED", bodyJson(dirOff.bodyAsText()).code())
            assertEquals(HttpStatusCode.Forbidden, client.get("/channels").status)
            assertEquals(HttpStatusCode.OK, client.get("/api/public/channel/owner_ch").status)
            assertEquals(HttpStatusCode.OK, client.get("/ch/owner_ch").status)

            // 关闭频道总开关：目录/直链/HTML 403，WebFinger 404
            setSetting(RuntimeConfigService.KEY_CHANNELS_ENABLED, "false")
            val chOff = client.get("/api/public/channel/owner_ch")
            assertEquals(HttpStatusCode.Forbidden, chOff.status)
            assertEquals("CHANNELS_DISABLED", bodyJson(chOff.bodyAsText()).code())
            val htmlOff = client.get("/ch/owner_ch")
            assertEquals(HttpStatusCode.Forbidden, htmlOff.status)
            assertEquals("no-store", htmlOff.headers[HttpHeaders.CacheControl])
            assertEquals(HttpStatusCode.NotFound, client.get("/.well-known/webfinger?resource=acct:owner_ch@example.com").status)

            // 恢复开关并验证已注销频道主不可见
            setSetting(RuntimeConfigService.KEY_CHANNELS_ENABLED, null)
            setSetting(RuntimeConfigService.KEY_CHANNEL_DIRECTORY_ENABLED, null)
            seedChannel("deleted_owner_ch", creatorId = "u3")
            transaction {
                Users.update({ Users.id eq "u3" }) { it[deletedAt] = System.currentTimeMillis() }
            }
            CacheService.invalidatePublicChannelsIfActive()
            assertEquals(HttpStatusCode.NotFound, client.get("/api/public/channel/deleted_owner_ch").status)
            assertEquals(HttpStatusCode.NotFound, client.get("/ch/deleted_owner_ch").status)

            // IP 黑名单对 HTML 路由生效
            setSetting(RuntimeConfigService.KEY_IP_BLOCKLIST, "localhost, 127.0.0.1")
            val blockedDir = client.get("/channels")
            assertEquals(HttpStatusCode.Forbidden, blockedDir.status)
            assertEquals("no-store", blockedDir.headers[HttpHeaders.CacheControl])
            val blockedPage = client.get("/ch/owner_ch")
            assertEquals(HttpStatusCode.Forbidden, blockedPage.status)
            assertEquals("no-store", blockedPage.headers[HttpHeaders.CacheControl])
        } finally {
            setSetting(RuntimeConfigService.KEY_CHANNELS_ENABLED, null)
            setSetting(RuntimeConfigService.KEY_CHANNEL_DIRECTORY_ENABLED, null)
            setSetting(RuntimeConfigService.KEY_IP_BLOCKLIST, null)
            AdminAccess.revokeAdmin("u1")
        }
    }

    @Test
    fun `directory and html preview enforce independent rate limits with retry after`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        seedChannel("limit_ch")

        repeat(30) { index ->
            val resp = client.get("/api/public/channels")
            assertEquals(HttpStatusCode.OK, resp.status, "dir json #${index + 1}")
        }
        val dirLimited = client.get("/api/public/channels")
        assertEquals(HttpStatusCode.TooManyRequests, dirLimited.status)
        assertEquals("60", dirLimited.headers[HttpHeaders.RetryAfter])
        assertEquals("no-store", dirLimited.headers[HttpHeaders.CacheControl])

        repeat(30) { index ->
            val resp = client.get("/channels")
            assertEquals(HttpStatusCode.OK, resp.status, "dir html #${index + 1}")
        }
        val dirPageLimited = client.get("/channels")
        assertEquals(HttpStatusCode.TooManyRequests, dirPageLimited.status)
        assertEquals("60", dirPageLimited.headers[HttpHeaders.RetryAfter])

        repeat(60) { index ->
            val resp = client.get("/ch/limit_ch")
            assertEquals(HttpStatusCode.OK, resp.status, "channel html #${index + 1}")
        }
        val pageLimited = client.get("/ch/limit_ch")
        assertEquals(HttpStatusCode.TooManyRequests, pageLimited.status)
        assertEquals("60", pageLimited.headers[HttpHeaders.RetryAfter])
        assertEquals("noindex, nofollow", pageLimited.headers["X-Robots-Tag"])
    }
}
