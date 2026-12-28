package com.maodouchat.server.db.migration

import com.maodouchat.server.db.ChannelMessageViews
import org.jetbrains.exposed.exceptions.ExposedSQLException
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** v14：既有库补 channel_message_views 表与 (chat_id, message_id) 索引；H2/PG SQL 兼容且幂等。 */
class ChannelMessageViewsMigrationTest {

    @Test
    fun `an existing v13 database gains channel_message_views table and index from v14`() {
        connectDatabase(postgresMode = false)
        val upToV13 = DatabaseMigrations.all.takeWhile { it.version <= 13 }
        assertEquals((1..13).toList(), MigrationRunner(upToV13).run())
        transaction {
            TransactionManager.current().exec("DROP TABLE IF EXISTS channel_message_views")
        }
        assertEquals(listOf(14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30), runDatabaseMigrations(), "既有 v13 库应补跑 v14/v15/v16/v17/v18/v19/v20/v21/v22/v23/v24/v25/v26/v27/v28/v29/v30")
        assertEquals(emptyList(), runDatabaseMigrations(), "v14/v15/v16/v17/v18/v19/v20/v21 迁移必须幂等")
        verifyTableAndConstraints()
    }

    @Test
    fun `v14 migration SQL is idempotent in PostgreSQL compatibility mode`() {
        connectDatabase(postgresMode = true)
        val upToV13 = DatabaseMigrations.all.takeWhile { it.version <= 13 }
        assertEquals((1..13).toList(), MigrationRunner(upToV13).run())
        transaction {
            TransactionManager.current().exec("DROP TABLE IF EXISTS channel_message_views")
        }
        assertEquals(listOf(14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30), runDatabaseMigrations())
        // 直接重跑 v14 apply() 验证 CREATE TABLE/INDEX IF NOT EXISTS 幂等。
        transaction {
            DatabaseMigrations.all.first { it.version == 14 }.apply()
        }
        verifyTableAndConstraints()
    }

    @Test
    fun `a fresh database reaches v14 with channel_message_views present`() {
        connectDatabase(postgresMode = false)
        assertEquals((1..30).toList(), runDatabaseMigrations())
        assertEquals(30, expectedMigrationVersion())
        assertEquals(30, appliedMigrationVersion())
        transaction {
            assertTrue(tableExists("channel_message_views"))
            assertTrue(indexExists("channel_message_views", "idx_channel_message_views_chat_message"))
        }
    }

    private fun verifyTableAndConstraints() {
        transaction {
            assertTrue(tableExists("channel_message_views"))
            assertTrue(indexExists("channel_message_views", "idx_channel_message_views_chat_message"))
            ChannelMessageViews.insert {
                it[chatId] = "ch_1"
                it[messageId] = "msg_1"
                it[viewerId] = "u1"
                it[viewedAt] = 1L
            }
            // 同一消息不同 viewer 允许
            ChannelMessageViews.insert {
                it[chatId] = "ch_1"
                it[messageId] = "msg_1"
                it[viewerId] = "u2"
                it[viewedAt] = 2L
            }
            assertEquals(2L, ChannelMessageViews.selectAll().count())
        }
        // 复合主键 (chat_id, message_id, viewer_id) 拦截重复插入
        assertFailsWith<ExposedSQLException> {
            transaction {
                ChannelMessageViews.insert {
                    it[chatId] = "ch_1"
                    it[messageId] = "msg_1"
                    it[viewerId] = "u1"
                    it[viewedAt] = 3L
                }
            }
        }
    }

    private fun connectDatabase(postgresMode: Boolean) {
        val mode = if (postgresMode) ";MODE=PostgreSQL" else ""
        Database.connect(
            "jdbc:h2:mem:channel_message_views_migration_${counter.incrementAndGet()}$mode;DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver",
            user = "sa",
            password = "",
        )
    }

    private fun tableExists(tableName: String): Boolean =
        TransactionManager.current().exec(
            "SELECT 1 FROM information_schema.tables WHERE LOWER(table_name) = '$tableName'",
        ) { result -> result.next() } == true

    private fun indexExists(tableName: String, indexName: String): Boolean =
        TransactionManager.current().exec(
            "SELECT 1 FROM information_schema.indexes " +
                "WHERE LOWER(table_name) = '$tableName' AND LOWER(index_name) = '$indexName'",
        ) { result -> result.next() } == true

    companion object {
        private val counter = AtomicInteger()
    }
}
