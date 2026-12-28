package com.maodouchat.server

import com.maodouchat.server.db.Chats
import com.maodouchat.server.model.ChatType
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.repository.FederationFollowerRepository
import java.util.UUID
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import org.jetbrains.exposed.sql.Database
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * **跨实例身份映射**：`(频道 actor, 对端 actor)` → 唯一的订阅关系。
 *
 * 这条链路此前是断的：入站 `Follow` 验签通过、回了 `Accept`，然后**什么都没留下**——
 * 运营方看不到"我的频道在别的实例上被谁订阅"，对端 `Undo` 也无从对应。
 *
 * 四个用例：① 记录后能列出；② **重复 Follow 幂等**（不长出第二行、`createdAt` 不被刷新）；
 * ③ 后到的 name/inbox 能补全；④ `undo` 只删这一条。
 */
class FederationFollowerMappingTest {

    private var database: Database? = null
    private val repo = FederationFollowerRepository()
    private val channel = "https://a.test/ap/channels/news"

    @BeforeTest
    fun setUp() {
        database = Database.connect(
            "jdbc:h2:mem:fedf-${UUID.randomUUID()};DB_CLOSE_DELAY=-1",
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

    @Test
    fun `record then list returns the mapping`() = runBlocking {
        assertTrue(
            repo.record(
                channelActorUri = channel,
                actorUri = "https://b.test/users/alice",
                actorName = "Alice",
                inboxUri = "https://b.test/users/alice/inbox",
                nowMs = 1000,
            ),
        )
        val rows = repo.list(channel)
        assertEquals(1, rows.size)
        assertEquals("https://b.test/users/alice", rows[0].actorUri)
        assertEquals("Alice", rows[0].actorName)
        assertEquals(1000L, rows[0].createdAt)
    }

    @Test
    fun `repeated follow is idempotent and keeps createdAt`() = runBlocking {
        repo.record(channelActorUri = channel, actorUri = "https://b.test/users/bob", nowMs = 1000)
        repo.record(
            channelActorUri = channel,
            actorUri = "https://b.test/users/bob",
            actorName = "Bob",
            inboxUri = "https://b.test/inbox",
            nowMs = 5000,
        )
        val rows = repo.list(channel)
        assertEquals(1, rows.size, "重复 Follow 不能长出第二行：$rows")
        assertEquals(1000L, rows[0].createdAt, "createdAt 是订阅开始时间，不该被重复投递刷新")
        assertEquals("Bob", rows[0].actorName, "后到的 name 应被补全")
        assertEquals("https://b.test/inbox", rows[0].inboxUri, "后到的 inbox 应被补全")
    }

    @Test
    fun `undo removes only that actor`() = runBlocking {
        repo.record(channelActorUri = channel, actorUri = "https://b.test/users/alice", nowMs = 1000)
        repo.record(channelActorUri = channel, actorUri = "https://b.test/users/bob", nowMs = 2000)
        assertTrue(repo.remove(channel, "https://b.test/users/alice"))
        val rows = repo.list(channel)
        assertEquals(1, rows.size)
        assertEquals("https://b.test/users/bob", rows[0].actorUri, "只删被 undo 的那一条")
        assertFalse(repo.remove(channel, "https://b.test/users/alice"), "已经删掉的再删应返回 false")
    }

    /**
     * **每个频道的订阅行数必须有上限**：入站 `Follow` 只要签名合法就会落库，而对端可以签
     * 任意多个不同的 actor URI——没有上限时一个恶意实例就能把表撑爆（公网可达路径 + 无界行）。
     * 到限后**只拒新增**，已有 actor 的字段补全仍然成功（否则重投会被误判成失败）。
     */
    @Test
    fun `followers per channel are capped but existing rows still updatable`() = runBlocking {
        assertTrue(repo.record(channelActorUri = channel, actorUri = "https://b.test/users/a", nowMs = 1, maxFollowers = 2))
        assertTrue(repo.record(channelActorUri = channel, actorUri = "https://b.test/users/b", nowMs = 2, maxFollowers = 2))
        // 第 3 个应被拒（不新增）
        assertFalse(
            repo.record(channelActorUri = channel, actorUri = "https://b.test/users/c", nowMs = 3, maxFollowers = 2),
            "到达上限后不应再新增行",
        )
        assertEquals(2, repo.list(channel).size, "表里仍只能有 2 行")
        // 已有 actor 的补全不受上限影响
        assertTrue(
            repo.record(channelActorUri = channel, actorUri = "https://b.test/users/a", actorName = "A", nowMs = 4, maxFollowers = 2),
            "已有 actor 的字段补全不应被上限拦住",
        )
        assertEquals("A", repo.list(channel).first { it.actorUri == "https://b.test/users/a" }.actorName)
    }

    @Test
    fun `different channels keep separate mappings`() = runBlocking {
        repo.record(channelActorUri = channel, actorUri = "https://b.test/users/alice", nowMs = 1000)
        repo.record(
            channelActorUri = "https://a.test/ap/channels/other",
            actorUri = "https://b.test/users/alice",
            nowMs = 2000,
        )
        assertEquals(1, repo.list(channel).size)
        assertEquals(1, repo.list("https://a.test/ap/channels/other").size)
    }
}

/**
 * 读取面：`GET /api/channels/{chatId}/federation-followers`。
 * 单独一个类是为了让它继承路由测试基座（需要 `moduleUnderTest()` 装配路由树）。
 */
class ChannelFederationFollowersRouteTest : ServerAuthzMatrixSupport() {

    @Test
    fun `non owner cannot read the follower list`() = io.ktor.server.testing.testApplication {
        application { moduleUnderTest() }
        val token = client.login("elena@example.com")
        val resp = client.get("/api/channels/ch_bound/federation-followers") {
            header(HttpHeaders.Authorization, bearer(token))
        }
        // 非频道主 → 403（授权先于功能开关：不能泄露"这个实例装了联邦"）
        assertEquals(HttpStatusCode.Forbidden, resp.status, resp.bodyAsText())
    }
}


/**
 * 出站读取面：`GET /api/channels/{chatId}/federation-following`。
 *
 * 与 `GET .../federation-followers`（对端关注我）**方向相反**——同一对
 * `(channel, actor)` 两个方向可以同时存在，所以两组端点和两张表都不能合并。
 */
class ChannelFederationFollowingRouteTest : ServerAuthzMatrixSupport() {

    private suspend fun seedChannelWithUsername(username: String): String {
        val chatId = seedGroup(emptyList(), creatorId = "u1", name = "Fed Channel", chatType = ChatType.CHANNEL)
        transaction {
            Chats.update({ Chats.id eq chatId }) { it[channelUsername] = username }
        }
        return chatId
    }

    @Test
    fun `non owner cannot read the following list`() = io.ktor.server.testing.testApplication {
        application { moduleUnderTest() }
        // **必须显式启动**：`application{}` 只是登记模块，不启动它就不会建库。
        // 少了这一步，后续 seed 会落到"上一个测试的 H2"里（本类第一版就是这么 403 的）。
        startApplication()
        // elena 不是 ch_bound 的频道主 → 403（授权先于功能开关，不泄露实例是否装了联邦）
        val token = client.login("elena@example.com")
        val resp = client.get("/api/channels/ch_bound/federation-following") {
            header(HttpHeaders.Authorization, bearer(token))
        }
        assertEquals(HttpStatusCode.Forbidden, resp.status, resp.bodyAsText())
    }

    @Test
    fun `owner sees pending and accepted rows`() = io.ktor.server.testing.testApplication {
        application { moduleUnderTest() }
        // 同上：先启动，再 seed，再写库。
        startApplication()
        val chatId = seedChannelWithUsername("following_news")
        val base = com.maodouchat.server.config.ServerConfig.baseUrl.trimEnd('/')
        val actor = "$base/ap/channels/following_news"
        val repo = com.maodouchat.server.repository.FederationFollowingRepository()
        runBlocking {
            repo.recordPending(channelActorUri = actor, actorUri = "https://b.test/users/bob", nowMs = 1000)
            repo.recordPending(channelActorUri = actor, actorUri = "https://c.test/users/carol", nowMs = 2000)
            repo.markAccepted(channelActorUri = actor, actorUri = "https://c.test/users/carol", nowMs = 3000)
        }

        val token = client.login("alex@example.com")   // u1，频道主
        val resp = client.get("/api/channels/$chatId/federation-following") {
            header(HttpHeaders.Authorization, bearer(token))
        }
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        val body = resp.bodyAsText()
        assertTrue(body.contains("https://b.test/users/bob"), body)
        assertTrue(body.contains("PENDING"), "未收到 Accept 的那条必须是 PENDING：$body")
        assertTrue(body.contains("ACCEPTED"), "收到 Accept 的那条必须是 ACCEPTED：$body")
    }
}
