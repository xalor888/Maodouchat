package com.maodouchat.server

import com.maodouchat.server.db.DbActivityPubDeliveryQueue
import com.maodouchat.server.db.FederationDeliveryQueue
import com.maodouchat.server.plugins.ActivityPubDeliveryPolicy
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 队列表的**真库**行为（B1 第十六片）。
 *
 * 内存实现已被单测覆盖；这里专门验证只有在 PG 上才成立的三件事：
 * 1. 唯一键让**重复入队只留一行**（幂等契约的数据库保证）；
 * 2. `due()` 的排序与到期过滤依赖真实 `long` 列比较；
 * 3. 放弃时**删行**而不是留一条 `attempts` 无限的记录。
 */
@Tag("postgres")
class PostgresActivityPubDeliveryQueueTest {

    private val inbox = "https://b.test/ap/channels/x/inbox"

    private fun newScopedDatabase(): String {
        val baseUrl = System.getenv("POSTGRES_TEST_DATABASE_URL")
            ?.takeIf(String::isNotBlank)
            ?: error("POSTGRES_TEST_DATABASE_URL is required for postgresIntegrationTest")
        val schema = "maodou_dq_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        DriverManager.getConnection(baseUrl).use { c ->
            c.createStatement().use { it.execute("CREATE SCHEMA \"$schema\"") }
        }
        val scopedUrl = baseUrl + if ('?' in baseUrl) "&currentSchema=$schema" else "?currentSchema=$schema"
        Database.connect(scopedUrl, driver = "org.postgresql.Driver")
        return schema
    }

    private fun freshQueue(now: Long = 0L): DbActivityPubDeliveryQueue {
        newScopedDatabase()
        transaction { SchemaUtils.create(FederationDeliveryQueue) }
        return DbActivityPubDeliveryQueue(clock = { now })
    }

    @Test
    fun `enqueue is idempotent on the real unique key`() {
        val queue = freshQueue()
        queue.enqueue(inbox, "a-1", """{"v":1}""", nowMs = 0)
        queue.enqueue(inbox, "a-1", """{"v":2}""", nowMs = 0)

        assertEquals(1, queue.size())
        assertEquals("""{"v":2}""", queue.due(0).single().payload)
    }

    @Test
    fun `due filters by time and orders ascending`() {
        val queue = freshQueue()
        queue.enqueue("https://c.test/inbox", "a-2", "y", nowMs = 0)
        queue.enqueue(inbox, "a-1", "x", nowMs = 0)
        queue.recordFailure("https://c.test/inbox", "a-2", nowMs = 0)

        assertEquals(listOf("a-1"), queue.due(0).map { it.activityId })
        assertEquals(2, queue.due(ActivityPubDeliveryPolicy.BASE_DELAY_MS).size)
    }

    @Test
    fun `failure reschedules and success deletes`() {
        val queue = freshQueue()
        queue.enqueue(inbox, "a-1", "x", nowMs = 0)

        assertTrue(queue.recordFailure(inbox, "a-1", nowMs = 0))
        assertEquals(1, queue.size())
        assertEquals(ActivityPubDeliveryPolicy.BASE_DELAY_MS, queue.due(ActivityPubDeliveryPolicy.BASE_DELAY_MS).single().nextAttemptAtMs)

        queue.recordSuccess(inbox, "a-1")
        assertEquals(0, queue.size())
    }

    @Test
    fun `give up removes the row instead of keeping it forever`() {
        val queue = freshQueue()
        queue.enqueue(inbox, "a-1", "x", nowMs = 0)
        var now = 0L
        var retried = true
        repeat(ActivityPubDeliveryPolicy.MAX_ATTEMPTS + 2) {
            if (retried) {
                retried = queue.recordFailure(inbox, "a-1", nowMs = now)
                now += ActivityPubDeliveryPolicy.MAX_DELAY_MS
            }
        }

        assertFalse(retried)
        assertEquals(0, queue.size())
    }
}
