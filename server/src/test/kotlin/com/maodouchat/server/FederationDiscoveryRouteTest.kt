package com.maodouchat.server

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.FederationFollowers
import com.maodouchat.server.model.ChatType
import com.maodouchat.server.plugins.FederationActorKey
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class FederationDiscoveryRouteTest : ServerAuthzMatrixSupport() {

    private suspend fun seedChannel(
        username: String,
        name: String = "Maodou News",
        description: String? = "Official announcements",
        creatorId: String = "u1",
    ): String {
        val chatId = seedGroup(emptyList(), creatorId = creatorId, name = name, chatType = ChatType.CHANNEL)
        transaction {
            Chats.update({ Chats.id eq chatId }) {
                it[channelUsername] = username
                it[groupAnnouncement] = description
            }
        }
        return chatId
    }

    private fun parseEd25519PublicKeyFromPem(pem: String) = KeyFactory.getInstance("Ed25519").generatePublic(
        X509EncodedKeySpec(
            Base64.getMimeDecoder().decode(
                pem.lineSequence()
                    .filterNot { it.startsWith("-----") }
                    .joinToString(""),
            ),
        ),
    )

    private fun hexToBytes(hex: String): ByteArray = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun `webfinger returns jrd json for valid public channel and is case insensitive`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        seedChannel("maodou_news")

        val base = ServerConfig.baseUrl.trimEnd('/')
        val resp = client.get("/.well-known/webfinger?resource=ACCT:Maodou_News@Example.COM")
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        assertEquals(
            "application/jrd+json",
            resp.headers[HttpHeaders.ContentType]?.substringBefore(';')?.trim()?.lowercase(),
        )

        val root = bodyJson(resp.bodyAsText())
        assertEquals("acct:maodou_news@example.com", root.string("subject"))
        val links = root["links"]!!.jsonArray
        assertEquals(1, links.size)
        val self = links[0].jsonObject
        assertEquals("self", self.string("rel"))
        assertEquals("application/activity+json", self.string("type"))
        assertEquals("$base/ap/channels/maodou_news", self.string("href"))
    }

    @Test
    fun `webfinger returns 400 for missing prefix missing host or blank resource`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        seedChannel("maodou_news")

        val invalidResources = listOf(
            null,
            "",
            "   ",
            "maodou_news@example.com",
            "https://example.com/ap/channels/maodou_news",
            "acct:maodou_news",
            "acct:maodou_news@",
            "acct:@example.com",
            "acct:a@b@example.com",
            "acct:ab@example.com",
            "acct:maodou_news@example.com/path",
        )
        for (resource in invalidResources) {
            val url = if (resource == null) {
                "/.well-known/webfinger"
            } else {
                "/.well-known/webfinger?resource=${java.net.URLEncoder.encode(resource, Charsets.UTF_8)}"
            }
            val resp = client.get(url)
            assertEquals(HttpStatusCode.BadRequest, resp.status, "resource=$resource body=${resp.bodyAsText()}")
            assertEquals("invalid resource", bodyJson(resp.bodyAsText()).string("error"))
        }
    }

    @Test
    fun `webfinger returns 404 for unknown username or non channel group`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        val groupId = seedGroup(listOf("u2"), name = "Private Group", chatType = ChatType.GROUP)
        transaction {
            Chats.update({ Chats.id eq groupId }) {
                it[channelUsername] = "not_a_channel"
            }
        }

        val unknownResp = client.get("/.well-known/webfinger?resource=acct:does_not_exist@example.com")
        assertEquals(HttpStatusCode.NotFound, unknownResp.status, unknownResp.bodyAsText())
        assertEquals("not found", bodyJson(unknownResp.bodyAsText()).string("error"))

        val groupResp = client.get("/.well-known/webfinger?resource=acct:not_a_channel@example.com")
        assertEquals(HttpStatusCode.NotFound, groupResp.status, groupResp.bodyAsText())
        assertEquals("not found", bodyJson(groupResp.bodyAsText()).string("error"))
    }

    @Test
    fun `webfinger enforces 60 per minute rate limit`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        seedChannel("wf_rate_ch")

        repeat(60) { index ->
            val resp = client.get("/.well-known/webfinger?resource=acct:wf_rate_ch@example.com")
            assertEquals(HttpStatusCode.OK, resp.status, "第 ${index + 1} 次请求应放行")
        }
        val limited = client.get("/.well-known/webfinger?resource=acct:wf_rate_ch@example.com")
        assertEquals(HttpStatusCode.TooManyRequests, limited.status, limited.bodyAsText())
    }

    @Test
    fun `actor document returns activity json Group actor with nullable summary and valid endpoints`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        seedChannel("fed_news", name = "Fed News", description = "Public federation feed")
        seedChannel("fed_empty_desc", name = "No Desc", description = null)

        val base = ServerConfig.baseUrl.trimEnd('/')
        val expectedBaseActor = "$base/ap/channels/fed_news"

        val resp = client.get("/ap/channels/fed_news")
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        assertEquals(
            "application/activity+json",
            resp.headers[HttpHeaders.ContentType]?.substringBefore(';')?.trim()?.lowercase(),
        )

        val actor = bodyJson(resp.bodyAsText())
        assertEquals(
            listOf("https://www.w3.org/ns/activitystreams", "https://w3id.org/security/v1"),
            actor["@context"]!!.jsonArray.map { it.jsonPrimitive.content },
        )
        assertEquals(expectedBaseActor, actor.string("id"))
        assertEquals("Group", actor.string("type"))
        assertEquals("fed_news", actor.string("preferredUsername"))
        assertEquals("Fed News", actor.string("name"))
        assertEquals("Public federation feed", actor.string("summary"))
        assertEquals("$expectedBaseActor/inbox", actor.string("inbox"))
        assertEquals("$expectedBaseActor/outbox", actor.string("outbox"))
        assertEquals("$expectedBaseActor/followers", actor.string("followers"))

        val publicKey = actor["publicKey"]!!.jsonObject
        assertEquals("$expectedBaseActor#main-key", publicKey.string("id"))
        assertEquals(expectedBaseActor, publicKey.string("owner"))
        val pem = publicKey.string("publicKeyPem")!!
        assertTrue(pem.startsWith("-----BEGIN PUBLIC KEY-----\n"), pem)
        assertTrue(pem.endsWith("\n-----END PUBLIC KEY-----"), pem)

        val nullSummaryResp = client.get("/ap/channels/fed_empty_desc")
        assertEquals(HttpStatusCode.OK, nullSummaryResp.status, nullSummaryResp.bodyAsText())
        assertEquals(JsonNull, bodyJson(nullSummaryResp.bodyAsText())["summary"])
    }

    @Test
    fun `actor public key pem is deterministic for same secret and verifies signatures from derived private key`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        seedChannel("fed_key_ch")

        val pem1 = bodyJson(client.get("/ap/channels/fed_key_ch").bodyAsText())["publicKey"]!!.jsonObject.string("publicKeyPem")!!
        val pem2 = bodyJson(client.get("/ap/channels/fed_key_ch").bodyAsText())["publicKey"]!!.jsonObject.string("publicKeyPem")!!
        assertEquals(pem1, pem2)

        val otherPem = FederationActorKey.derivePublicKeyPem("different-jwt-secret-for-rotation-test-123456")
        assertNotEquals(pem1, otherPem)

        // Verify the PEM public key matches the Ed25519 private key derived from the same HKDF seed.
        val derivedPair = FederationActorKey.deriveKeyPairFromSeed(FederationActorKey.deriveSeed(ServerConfig.jwtSecret))
        val payload = "maodou-federation-signature-check".toByteArray(Charsets.UTF_8)
        val sig = Signature.getInstance("Ed25519").run {
            initSign(derivedPair.private)
            update(payload)
            sign()
        }
        val verified = Signature.getInstance("Ed25519").run {
            initVerify(parseEd25519PublicKeyFromPem(pem1))
            update(payload)
            verify(sig)
        }
        assertTrue(verified, "PEM 公钥必须能验证由同一 HKDF 种子派生私钥生成的 Ed25519 签名")

        // RFC 8032 §7.1 TEST 1 known-answer check for seed -> public key derivation.
        val rfcSeed = hexToBytes("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60")
        val rfcExpectedPub = hexToBytes("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a")
        val rfcActualSpki = FederationActorKey.deriveKeyPairFromSeed(rfcSeed).public.encoded
        assertEquals(
            rfcExpectedPub.toList(),
            rfcActualSpki.takeLast(32),
            "Ed25519 公钥派生必须符合 RFC 8032 §7.1 TEST 1 测试向量",
        )
    }

    @Test
    fun `actor document returns 404 for unknown channel or non channel group`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        val groupId = seedGroup(listOf("u2"), name = "Private Group", chatType = ChatType.GROUP)
        transaction {
            Chats.update({ Chats.id eq groupId }) {
                it[channelUsername] = "not_a_channel_actor"
            }
        }

        assertEquals(HttpStatusCode.NotFound, client.get("/ap/channels/does_not_exist").status)
        assertEquals(HttpStatusCode.NotFound, client.get("/ap/channels/not_a_channel_actor").status)
        assertEquals(HttpStatusCode.NotFound, client.get("/ap/channels/ab").status)
    }

    @Test
    fun `inbox returns 501 FEDERATION_NOT_IMPLEMENTED for both known and unknown channels`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        seedChannel("fed_inbox_ch")

        for (username in listOf("fed_inbox_ch", "does_not_exist")) {
            val resp = client.post("/ap/channels/$username/inbox") {
                contentType(ContentType("application", "activity+json"))
                setBody("""{"type":"Follow"}""")
            }
            assertEquals(HttpStatusCode.NotImplemented, resp.status, "username=$username body=${resp.bodyAsText()}")
            val body = bodyJson(resp.bodyAsText())
            assertEquals("federation inbox not implemented", body.string("error"))
            assertEquals("FEDERATION_NOT_IMPLEMENTED", body.string("code"))
        }
    }
    @Test
    fun `outbox returns empty ordered collection for a public channel`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        seedChannel("outbox_news")
        val actorResp = client.get("/ap/channels/outbox_news")
        val actorStatus = actorResp.status
        actorResp.bodyAsText()
        val response = client.get("/ap/channels/outbox_news/outbox")
        val body = response.bodyAsText()
        assertEquals(HttpStatusCode.OK, actorStatus, "actor status")
        assertEquals(HttpStatusCode.OK, response.status, body)
        assertTrue(body.contains("\"OrderedCollection\""), body)
        assertTrue(body.contains("\"totalItems\":0"), body)
        assertTrue(body.contains("/ap/channels/outbox_news/outbox"), body)
    }

    @Test
    fun `outbox 404s for unknown channel`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        seedChannel("outbox_known2")
        val response = client.get("/ap/channels/does_not_exist/outbox")
        assertEquals(HttpStatusCode.NotFound, response.status)
    }


    /**
     * **订阅关系落库后，followers 集合必须反映它**。
     *
     * 这条用例覆盖的正是本轮修掉的那句过时注释：`federation_followers` 落地之前，
     * 端点回 `totalItems:0` 是"如实"（确实没有订阅者）；落地之后仍是 0 就成了**谎报**。
     * 断言：记两条订阅 → 集合里出现两个 actor URI、计数为 2；
     * 解绑一条 → 只剩一个。
     */
    @Test
    fun `followers collection reflects recorded remote subscribers`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        seedChannel("real_followers")
        val repo = com.maodouchat.server.repository.FederationFollowerRepository()
        val actor = "${ServerConfig.baseUrl.trimEnd('/')}/ap/channels/real_followers"
        kotlinx.coroutines.runBlocking {
            repo.record(channelActorUri = actor, actorUri = "https://b.test/users/bob")
            repo.record(channelActorUri = actor, actorUri = "https://c.test/users/carol")
        }

        val first = client.get("/ap/channels/real_followers/followers")
        val firstBody = first.bodyAsText()
        assertEquals(HttpStatusCode.OK, first.status, firstBody)
        assertTrue(firstBody.contains("\"totalItems\":2"), "应反映两条订阅：$firstBody")
        assertTrue(firstBody.contains("https://b.test/users/bob"), firstBody)
        assertTrue(firstBody.contains("https://c.test/users/carol"), firstBody)

        kotlinx.coroutines.runBlocking { repo.remove(actor, "https://b.test/users/bob") }
        val secondBody = client.get("/ap/channels/real_followers/followers").bodyAsText()
        assertTrue(secondBody.contains("\"totalItems\":1"), "解绑后应只剩一条：$secondBody")
        assertTrue(!secondBody.contains("https://b.test/users/bob"), secondBody)
    }

    /**
     * **`totalItems` 必须是真实条数，不是"这一页有几条"**。
     *
     * 这条用例刻意让订阅数**超过 `list()` 的显示上限（200）**——只有这样才能区分
     * `count()` 与 `list().size` 两种实现。此前我用的是后者：订阅者超过 200 时会**少报**，
     * 而 JSON 结构完全合法、数字看起来也合理，只是不是真的。
     *
     * 断言：`totalItems = 205`（真实），`orderedItems` 只有 200 条（显示上限）。
     */
    @Test
    fun `followers totalItems reports true count beyond the display limit`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        seedChannel("many_followers")
        val actor = "${ServerConfig.baseUrl.trimEnd('/')}/ap/channels/many_followers"
        // 批量直插：205 条走 `record()` 的话是 205 个事务，太慢；这里只是造数据。
        transaction {
            repeat(205) { i ->
                FederationFollowers.insert {
                    it[id] = "fedf_test_$i"
                    it[channelActorUri] = actor
                    it[actorUri] = "https://b.test/users/u$i"
                    it[actorName] = "U$i"
                    it[inboxUri] = null
                    it[createdAt] = 1_000L + i
                }
            }
        }

        val resp = client.get("/ap/channels/many_followers/followers")
        val body = resp.bodyAsText()
        assertEquals(HttpStatusCode.OK, resp.status, body)
        assertTrue(body.contains("\"totalItems\":205"), "totalItems 必须是真实条数 205：$body")
        val items = bodyJson(body)["orderedItems"]!!.jsonArray
        assertEquals(200, items.size, "orderedItems 受显示上限约束（200）")
    }

    /**
     * **分页要真的能取到第二页**。
     *
     * 上一轮把 `totalItems` 改成真实总数后，集合里仍只给一页（200 条）且**没有下一页指针**——
     * 那是"说得出总数、拿不到剩下的"。现在入口给 `first`，页给 `next`。
     *
     * 断言：205 条时，入口 `totalItems=205` + `first`；第 2 页正好 5 条且**没有 `next`**。
     */
    @Test
    fun `followers collection paginates beyond the first page`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        seedChannel("paged_followers")
        val actor = "${ServerConfig.baseUrl.trimEnd('/')}/ap/channels/paged_followers"
        transaction {
            repeat(205) { i ->
                FederationFollowers.insert {
                    it[id] = "fedf_page_$i"
                    it[channelActorUri] = actor
                    it[actorUri] = "https://b.test/users/p$i"
                    it[actorName] = null
                    it[inboxUri] = null
                    it[createdAt] = 1_000L + i
                }
            }
        }

        val entry = bodyJson(client.get("/ap/channels/paged_followers/followers").bodyAsText())
        assertEquals(205, entry["totalItems"]!!.jsonPrimitive.content.toInt())
        assertTrue(entry["first"]!!.jsonPrimitive.content.endsWith("?page=1"), entry.toString())

        val page2 = bodyJson(client.get("/ap/channels/paged_followers/followers?page=2").bodyAsText())
        assertEquals("OrderedCollectionPage", page2["type"]!!.jsonPrimitive.content)
        assertEquals(5, page2["orderedItems"]!!.jsonArray.size, "第 2 页应是剩下的 5 条")
        assertTrue(page2["next"] == null, "最后一页不应再有 next：$page2")
    }

    @Test
    fun `followers collection is empty for a public channel`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        seedChannel("followers_news")
        val resp = client.get("/ap/channels/followers_news/followers")
        val body = resp.bodyAsText()
        assertEquals(HttpStatusCode.OK, resp.status, body)
        assertTrue(body.contains("\"OrderedCollection\""), body)
        assertTrue(body.contains("\"totalItems\":0"), body)
        assertTrue(body.contains("/ap/channels/followers_news/followers"), body)
    }


    @Test
    fun `inbox stays 501 when no processor is injected`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        seedChannel("inbox_news")

        val resp = client.post("/ap/channels/inbox_news/inbox") {
            setBody("""{"type":"Follow"}""")
        }
        assertEquals(HttpStatusCode.NotImplemented, resp.status)
    }
}
