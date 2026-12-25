package com.maodouchat.server

import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.plugins.ActivityPubInboxProcessor
import com.maodouchat.server.plugins.ActivityPubOutboundSigner
import com.maodouchat.server.plugins.ActivityPubRemoteKeyResolver
import com.maodouchat.server.plugins.BoundedRateLimiter
import com.maodouchat.server.plugins.configureFederationDiscoveryRoutes
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.repository.FederationFollowingRepository
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.spec.NamedParameterSpec
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * **出站订阅的闭环：`PENDING` → 收到 `Accept` → `ACCEPTED`。**
 *
 * 这条链路此前两头都断：
 * 1. `POST /api/channels/{chatId}/federation-follow` 把 `Follow` 入队后返回 202，**不留任何痕迹**；
 * 2. 入站 `Accept` 能被 `parseAccept` 解析、响应里也会回 `"type":"Accept"`，但**没有落库动作**
 *    （改前 `grep outcome.accept` 在路由里 0 命中）。
 *
 * 于是运营方主动关注对端之后，永远无法回答"我关注了谁、对端到底接受了没有"——
 * 这正是 B2「跨实例身份映射」缺的那一半（另一半是对端关注我，见 `federation_followers`）。
 */
class FederationFollowingAcceptRouteTest {

    private var database: Database? = null
    private val repo = FederationFollowingRepository()

    private val base = "https://a.test"
    private val ourChannel = "$base/ap/channels/news"
    private val peerActor = "https://b.test/users/bob"
    private val peerKeyId = "$peerActor#main-key"

    private val now = 1_700_000_000_000L
    private val date = DateTimeFormatter.RFC_1123_DATE_TIME
        .format(ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(now), ZoneOffset.UTC))

    private fun newKey(): KeyPair = KeyPairGenerator.getInstance("Ed25519")
        .apply { initialize(NamedParameterSpec.ED25519) }
        .generateKeyPair()

    private fun pemOf(pair: KeyPair): String =
        "-----BEGIN PUBLIC KEY-----\n" +
            Base64.getEncoder().encodeToString(pair.public.encoded).chunked(64).joinToString("\n") +
            "\n-----END PUBLIC KEY-----"

    @BeforeTest
    fun setUp() {
        database = Database.connect(
            "jdbc:h2:mem:fedaccept-${UUID.randomUUID()};DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver",
            user = "sa",
            password = "",
        )
        initDatabase()
    }

    @AfterTest
    fun tearDown() {
        database = null
    }

    private fun processorWith(key: KeyPair) = ActivityPubInboxProcessor(
        localBaseUrl = base,
        resolveKey = { id ->
            if (id == peerKeyId) {
                Result.success(ActivityPubRemoteKeyResolver.ResolvedKey(peerKeyId, peerActor, pemOf(key)))
            } else {
                Result.failure(IllegalStateException("unknown key $id"))
            }
        },
        clock = { now },
    )

    /** 对端接受我们关注的 `Accept`：内层 Follow 的 actor 必须是**本实例**的频道，object 是对端。 */
    private fun acceptBody(): ByteArray =
        """{"type":"Accept","actor":"$peerActor","object":{"type":"Follow","actor":"$ourChannel","object":"$peerActor"}}"""
            .toByteArray()

    private fun postAccept(key: KeyPair, body: ByteArray): Pair<HttpStatusCode, String> {
        var result: Pair<HttpStatusCode, String>? = null
        testApplication {
            application {
                configureSerialization()
                routing {
                    configureFederationDiscoveryRoutes(
                        rateLimiter = BoundedRateLimiter(),
                        baseUrlProvider = { base },
                        inboxProcessor = processorWith(key),
                    )
                }
            }
            val signed = ActivityPubOutboundSigner.buildSignedHeaders(
                method = "POST",
                path = "/ap/channels/news/inbox",
                host = "localhost",
                dateHeader = date,
                body = body,
                keyId = peerKeyId,
                privateKey = key.private,
            )
            val resp = client.post("/ap/channels/news/inbox") {
                contentType(ContentType.parse("application/activity+json"))
                header(HttpHeaders.Host, "localhost")
                signed.forEach { (k, v) -> if (k != "host") header(k, v) }
                setBody(body)
            }
            result = resp.status to resp.bodyAsText()
        }
        return requireNotNull(result)
    }

    @Test
    fun `pending follow becomes accepted after inbound Accept`() = runBlocking {
        assertTrue(repo.recordPending(channelActorUri = ourChannel, actorUri = peerActor, nowMs = now))
        assertEquals(
            FederationFollowingRepository.STATUS_PENDING,
            repo.list(ourChannel).single().status,
            "前置：应已有一条 PENDING",
        )

        val key = newKey()
        val (status, body) = postAccept(key, acceptBody())
        assertEquals(HttpStatusCode.Accepted, status, body)

        val entry = repo.list(ourChannel).single()
        assertEquals(FederationFollowingRepository.STATUS_ACCEPTED, entry.status, "Accept 之后应变成 ACCEPTED")
        // **`acceptedAt` 用的是真实挂钟，不是测试注入的那个**：路由层没有时钟注入点
        // （`markAccepted` 的 `nowMs` 默认 `System.currentTimeMillis()`）。
        // 第一版断言写成 `assertEquals(now, ...)`，跑出来是 1798187169744——那是测试写错了前提，
        // 不是代码错了。这里只断言"被写入了"，且不早于 createdAt。
        val acceptedAt = assertNotNull(entry.acceptedAt, "acceptedAt 应被写入")
        assertTrue(acceptedAt >= entry.createdAt, "acceptedAt 不应早于 createdAt（$acceptedAt < ${entry.createdAt}）")
    }

    @Test
    fun `accept without matching pending row does not create one`() = runBlocking {
        val key = newKey()
        val (status, _) = postAccept(key, acceptBody())
        assertEquals(HttpStatusCode.Accepted, status)
        assertTrue(
            repo.list(ourChannel).isEmpty(),
            "没有对应的待确认关系时，不能凭空造一行：${repo.list(ourChannel)}",
        )
    }
}
