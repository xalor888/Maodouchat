package com.maodouchat.server

import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.repository.FederationFollowerRepository
import java.util.UUID
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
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
