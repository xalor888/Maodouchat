package com.maodouchat.server

import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.plugins.ActivityPubInboxProcessor
import com.maodouchat.server.plugins.ActivityPubOutboundSigner
import com.maodouchat.server.plugins.ActivityPubRemoteKeyResolver
import com.maodouchat.server.plugins.BoundedRateLimiter
import com.maodouchat.server.plugins.configureFederationDiscoveryRoutes
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.repository.FederationFollowerRepository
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
import java.security.Signature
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
import kotlin.test.assertTrue

/**
 * **入站 `Undo` 要真的解绑**——这是一条**路由级**用例（真签名、真库、真 inbox 路由）。
 *
 * 为什么单独写它：`FederationFollowerMappingTest` 只测了仓库的 `remove`，
 * 证明不了"路由在收到 `Undo` 时会去调它"。而此前 `undo` **只出现在响应的 `type` 字段里**，
 * 关系表那一行永远不会被删——运营方会看到一个已经退订的 actor 一直挂在订阅列表上。
 *
 * 断言链：先落一条订阅 → POST 一个**真签名**的 `Undo` → 202 → 那一行没了；
 * 同时验证 `Follow` 之外的 `Undo` 不会误删别的 actor。
 */
class FederationFollowerUndoRouteTest {

    private var database: Database? = null
    private val repo = FederationFollowerRepository()

    private val base = "https://a.test"
    private val channelActor = "$base/ap/channels/news"
    private val actorB = "https://b.test/users/bob"
    private val keyIdB = "$actorB#main-key"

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
            "jdbc:h2:mem:fedundo-${UUID.randomUUID()};DB_CLOSE_DELAY=-1",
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

    /**
     * **`Follow` 的 `object` 必须正好是收件路径上那个频道**。
     *
     * `parseFollow` 只校验"指向本实例的某个频道"，不校验是不是这一个；而落库用的是
     * **路径里的 username**。于是"发给 A、投到 B 的收件箱"会被记成 B 的订阅者——
     * 关系与对端真实意图不符，`followers` 集合也就不可信了。
     */
    /**
     * **撤销的目标必须就是收件路径上那个频道**（与 `Follow` 的 `OBJECT_MISMATCH` 对称）。
     *
     * 否则"发给 A 的撤销、投到 B 的收件箱"会去解绑 **A** 的订阅关系——跨频道写别人的状态。
     */
    @Test
    fun `undo targeting another channel is rejected and leaves rows intact`() = runBlocking {
        repo.record(channelActorUri = channelActor, actorUri = actorB, nowMs = now)
        val keyB = newKey()
        val processor = ActivityPubInboxProcessor(
            localBaseUrl = base,
            resolveKey = { id ->
                if (id == keyIdB) {
                    Result.success(ActivityPubRemoteKeyResolver.ResolvedKey(keyIdB, actorB, pemOf(keyB)))
                } else {
                    Result.failure(IllegalStateException("unknown key $id"))
                }
            },
            clock = { now },
        )
        // 撤销目标是**另一个**频道，但投到 news 的收件箱
        val body = """{"type":"Undo","actor":"$actorB","object":{"type":"Follow","actor":"$actorB","object":"$base/ap/channels/other"}}"""
            .toByteArray()

        testApplication {
            application {
                configureSerialization()
                routing {
                    configureFederationDiscoveryRoutes(
                        rateLimiter = BoundedRateLimiter(),
                        baseUrlProvider = { base },
                        inboxProcessor = processor,
                    )
                }
            }
            val signed = ActivityPubOutboundSigner.buildSignedHeaders(
                method = "POST",
                path = "/ap/channels/news/inbox",
                host = "localhost",
                dateHeader = date,
                body = body,
                keyId = keyIdB,
                privateKey = keyB.private,
            )
            val resp = client.post("/ap/channels/news/inbox") {
                contentType(ContentType.parse("application/activity+json"))
                header(HttpHeaders.Host, "localhost")
                signed.forEach { (k, v) -> if (k != "host") header(k, v) }
                setBody(body)
            }
            assertEquals(HttpStatusCode.BadRequest, resp.status, resp.bodyAsText())
        }
        assertEquals(1, repo.list(channelActor).size, "错目标的撤销不应删掉本频道的订阅")
    }

    @Test
    fun `follow addressed to another channel is rejected`() = runBlocking {
        val keyB = newKey()
        val processor = ActivityPubInboxProcessor(
            localBaseUrl = base,
            resolveKey = { id ->
                if (id == keyIdB) {
                    Result.success(
                        ActivityPubRemoteKeyResolver.ResolvedKey(keyIdB, actorB, pemOf(keyB)),
                    )
                } else {
                    Result.failure(IllegalStateException("unknown key $id"))
                }
            },
            clock = { now },
        )
        // object 指向**另一个**频道，但投到 news 的收件箱
        val body = """{"type":"Follow","actor":"$actorB","object":"$base/ap/channels/other"}""".toByteArray()

        testApplication {
            application {
                configureSerialization()
                routing {
                    configureFederationDiscoveryRoutes(
                        rateLimiter = BoundedRateLimiter(),
                        baseUrlProvider = { base },
                        inboxProcessor = processor,
                    )
                }
            }
            val signed = ActivityPubOutboundSigner.buildSignedHeaders(
                method = "POST",
                path = "/ap/channels/news/inbox",
                host = "localhost",
                dateHeader = date,
                body = body,
                keyId = keyIdB,
                privateKey = keyB.private,
            )
            val resp = client.post("/ap/channels/news/inbox") {
                contentType(ContentType.parse("application/activity+json"))
                header(HttpHeaders.Host, "localhost")
                signed.forEach { (k, v) -> if (k != "host") header(k, v) }
                setBody(body)
            }
            assertEquals(HttpStatusCode.BadRequest, resp.status, resp.bodyAsText())
            assertTrue(resp.bodyAsText().contains("OBJECT_MISMATCH"), resp.bodyAsText())
        }
        assertTrue(repo.list(channelActor).isEmpty(), "被拒的 Follow 不应落库")
    }

    @Test
    fun `inbound Undo unbinds the follower and leaves other actors alone`() = runBlocking {
        // 两条订阅：只有 bob 会被 Undo 解绑
        repo.record(channelActorUri = channelActor, actorUri = actorB, nowMs = now)
        repo.record(channelActorUri = channelActor, actorUri = "https://b.test/users/carol", nowMs = now)
        assertEquals(2, repo.list(channelActor).size, "前置：应已有两条订阅")

        val keyB = newKey()
        val processor = ActivityPubInboxProcessor(
            localBaseUrl = base,
            resolveKey = { id ->
                if (id == keyIdB) {
                    Result.success(
                        ActivityPubRemoteKeyResolver.ResolvedKey(
                            keyId = keyIdB,
                            ownerUri = actorB,
                            publicKeyPem = pemOf(keyB),
                        ),
                    )
                } else {
                    Result.failure(IllegalStateException("unknown key $id"))
                }
            },
            clock = { now },
        )

        val undoBody = """{"type":"Undo","actor":"$actorB","object":{"type":"Follow","actor":"$actorB","object":"$channelActor"}}"""
            .toByteArray()

        testApplication {
            application {
                // 生产装配里 `call.respond(JsonObject)` 依赖序列化插件；只装 routing 的话
                // 响应协商会直接回 406（这就是本次第一版拿到 406 的原因）。
                configureSerialization()
                routing {
                    configureFederationDiscoveryRoutes(
                        rateLimiter = BoundedRateLimiter(),
                        baseUrlProvider = { base },
                        inboxProcessor = processor,
                    )
                }
            }
            val signed = ActivityPubOutboundSigner.buildSignedHeaders(
                method = "POST",
                path = "/ap/channels/news/inbox",
                host = "localhost",
                dateHeader = date,
                body = undoBody,
                keyId = keyIdB,
                privateKey = keyB.private,
            )
            val resp = client.post("/ap/channels/news/inbox") {
                contentType(ContentType.parse("application/activity+json"))
                header(HttpHeaders.Host, "localhost")
                signed.forEach { (k, v) -> if (k != "host") header(k, v) }
                setBody(undoBody)
            }
            assertEquals(HttpStatusCode.Accepted, resp.status, resp.bodyAsText())
        }

        val remaining = repo.list(channelActor)
        assertEquals(1, remaining.size, "Undo 之后应只剩一条订阅：$remaining")
        assertEquals("https://b.test/users/carol", remaining[0].actorUri, "被解绑的必须是 bob，不能误删别人")
    }
}
