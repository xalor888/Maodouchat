package com.maodouchat.server.db.migration

import com.maodouchat.server.db.Chats
import org.jetbrains.exposed.exceptions.ExposedSQLException
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** v12：既有库补 chats.channel_username 列与唯一索引；新库直接由表定义建列与索引。 */
class ChatChannelUsernameMigrationTest {

    @Test
    fun `an existing v11 database gains channel_username and unique index from v12`() {
        connectDatabase()
        val upToV11 = DatabaseMigrations.all.takeWhile { it.version <= 11 }
        assertEquals((1..11).toList(), MigrationRunner(upToV11).run())
        transaction {
            TransactionManager.current().exec("ALTER TABLE chats DROP COLUMN channel_username")
        }
        assertEquals(listOf(12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30), runDatabaseMigrations(), "既有 v11 库应补跑 v12/v13/v14/v15/v16/v17/v18/v19/v20/v21/v22/v23/v24/v25/v26/v27/v28/v29/v30")
        assertEquals(emptyList(), runDatabaseMigrations(), "v12/v13/v14/v15/v16/v17/v18/v19/v20/v21 迁移必须幂等")
        transaction {
            assertTrue(columnExists("chats", "channel_username"))
            assertTrue(Chats.columns.any { it.name == "channel_username" })
            assertTrue(indexExists("chats", "uq_chats_channel_username"))
            // 重复 NULL 不冲突；相同非 NULL 值受唯一索引拦截
            Chats.insert {
                it[id] = "ch_null_1"
                it[chatType] = "CHANNEL"
                it[channelUsername] = null
            }
            Chats.insert {
                it[id] = "ch_null_2"
                it[chatType] = "CHANNEL"
                it[channelUsername] = null
            }
            Chats.insert {
                it[id] = "ch_dup_1"
                it[chatType] = "CHANNEL"
                it[channelUsername] = "news_room"
            }
        }
        assertFailsWith<ExposedSQLException> {
            transaction {
                Chats.insert {
                    it[id] = "ch_dup_2"
                    it[chatType] = "CHANNEL"
                    it[channelUsername] = "news_room"
                }
            }
        }
    }

    @Test
    fun `a fresh database reaches v12 with the column present`() {
        connectDatabase()
        assertEquals((1..30).toList(), runDatabaseMigrations())
        assertEquals(30, expectedMigrationVersion())
        assertEquals(30, appliedMigrationVersion())
        transaction { assertTrue(columnExists("chats", "channel_username")) }
    }

    private fun connectDatabase() {
        Database.connect(
            "jdbc:h2:mem:chat_channel_username_migration_${counter.incrementAndGet()};DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver",
            user = "sa",
            password = "",
        )
    }

    private fun columnExists(tableName: String, columnName: String): Boolean =
        TransactionManager.current().exec(
            "SELECT 1 FROM information_schema.columns " +
                "WHERE LOWER(table_name) = '$tableName' AND LOWER(column_name) = '$columnName'",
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
