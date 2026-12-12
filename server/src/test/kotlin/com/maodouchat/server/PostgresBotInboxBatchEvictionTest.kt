package com.maodouchat.server

import com.maodouchat.server.db.BotUpdateInbox
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.repository.BotCreateResult
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.create
import com.maodouchat.server.repository.enqueueUpdates
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * 第 21 轮真实 PostgreSQL 守卫：批量淘汰不是 H2 的逐 bot 回退分支。
 *
 * 这条测试必须走真 PG，否则 `DELETE ... USING` / 参数数量 / `(bot_id, id)` 索引路径
 * 都不会被执行；H2 分支只能证明语义，不能证明生产 SQL 能跑。
 */
@Tag("postgres")
class PostgresBotInboxBatchEvictionTest {

    private var database: Database? = null
    private var baseUrl: String? = null
    private var schema: String? = null

    private fun connect() {
        val url = System.getenv("POSTGRES_TEST_DATABASE_URL")
            ?.takeIf(String::isNotBlank)
            ?: error("POSTGRES_TEST_DATABASE_URL is required for postgresIntegrationTest")
        require(url.startsWith("jdbc:postgresql://")) { "PostgreSQL integration URL required" }
        baseUrl = url
        val scoped = "maodou_bi_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        require(scoped.matches(Regex("^maodou_bi_[a-f0-9]{12}$")))
        schema = scoped
        DriverManager.getConnection(url).use { connection ->
            connection.createStatement().use { it.execute("CREATE SCHEMA \"$scoped\"") }
        }
        val scopedUrl = url + if ('?' in url) "&currentSchema=$scoped" else "?currentSchema=$scoped"
        database = Database.connect(scopedUrl, driver = "org.postgresql.Driver")
        initDatabase()
        transaction {
            Users.insert {
                it[id] = OWNER
                it[name] = OWNER
                it[email] = "$OWNER@test.local"
                it[passwordHash] = "x"
            }
        }
    }

    @AfterEach
    fun close() {
        val base = baseUrl
        val scoped = schema
        database?.let(TransactionManager::closeAndUnregister)
        database = null
        if (base != null && scoped != null) {
            DriverManager.getConnection(base).use { connection ->
                connection.createStatement().use { it.execute("DROP SCHEMA IF EXISTS \"$scoped\" CASCADE") }
            }
        }
        baseUrl = null
        schema = null
    }

    @Test
    fun `postgres batch eviction keeps every bot at exactly 500 rows`() = runBlocking {
        connect()
        val bots = (0 until 5).map { index ->
            val created = BotRepository.create(OWNER, "Batch $index", "batch_evict_$index", null)
            assertIs<BotCreateResult.Success>(created)
            created.bot.id
        }
        val now = System.currentTimeMillis()
        transaction {
            bots.forEach { botId ->
                repeat(500) { seq ->
                    BotUpdateInbox.insert {
                        it[BotUpdateInbox.botId] = botId
                        it[BotUpdateInbox.updateJson] = """{"seed":$seq}"""
                        it[BotUpdateInbox.createdAt] = now - (500 - seq)
                    }
                }
            }
        }

        BotRepository.enqueueUpdates(bots.map { it to """{"event":"postgres"}""" })

        val counts = transaction {
            BotUpdateInbox.selectAll()
                .where { BotUpdateInbox.botId inList bots }
                .map { it[BotUpdateInbox.botId] }
        }.groupingBy { it }.eachCount()
        assertEquals(bots.toSet(), counts.keys, "每个 bot 都必须有 inbox 行")
        counts.values.forEach { count ->
            assertEquals(500, count, "PostgreSQL 批量淘汰必须精确守住 500：$counts")
        }
        val newest = transaction {
            bots.associateWith { botId ->
                BotUpdateInbox.selectAll()
                    .where { BotUpdateInbox.botId eq botId }
                    .orderBy(BotUpdateInbox.id to org.jetbrains.exposed.sql.SortOrder.DESC)
                    .limit(1)
                    .single()[BotUpdateInbox.updateJson]
            }
        }
        newest.values.forEach { body ->
            assertEquals("""{"event":"postgres"}""", body, "最新事件必须保留，淘汰的只能是最旧行")
        }
    }

    @Test
    fun `backlog above the cap is trimmed by the exact overflow`() = runBlocking {
        connect()
        val created = BotRepository.create(OWNER, "Backlog", "batch_backlog", null)
        assertIs<BotCreateResult.Success>(created)
        val bot = created.bot.id
        val now = System.currentTimeMillis()
        transaction {
            repeat(505) { seq ->
                BotUpdateInbox.insert {
                    it[BotUpdateInbox.botId] = bot
                    it[BotUpdateInbox.updateJson] = """{"seed":$seq}"""
                    it[BotUpdateInbox.createdAt] = now - (505 - seq)
                }
            }
        }

        BotRepository.enqueueUpdates(listOf(bot to """{"event":"postgres"}"""))

        val rows = transaction {
            BotUpdateInbox.selectAll()
                .where { BotUpdateInbox.botId eq bot }
                .orderBy(BotUpdateInbox.id to org.jetbrains.exposed.sql.SortOrder.ASC)
                .map { it[BotUpdateInbox.updateJson] }
        }
        assertEquals(500, rows.size, "505 积压 + 1 新事件后必须只留 500 行")
        assertEquals("""{"seed":6}""", rows.first(), "必须一次淘汰 6 条最旧行，而不是只淘汰 1 条")
        assertEquals("""{"event":"postgres"}""", rows.last())
    }

    private companion object {
        const val OWNER = "u1"
    }
}
