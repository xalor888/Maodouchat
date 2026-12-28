package com.maodouchat.server.db.migration

import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** v20：既有 v19 库补 channel_post_comments 表及两个索引；新库建表即含该表与索引；H2/PG 兼容模式均幂等。 */
class ChannelPostCommentsMigrationTest {

    @Test
    fun `an existing v19 database gains channel_post_comments and indexes from v20`() {
        verifyExistingV19Upgrade(postgresMode = false)
    }

    @Test
    fun `v20 migration SQL is idempotent in PostgreSQL compatibility mode`() {
        verifyExistingV19Upgrade(postgresMode = true)
    }

    @Test
    fun `a fresh database reaches v20 with channel_post_comments and indexes present`() {
        verifyFreshDatabase(postgresMode = false)
    }

    @Test
    fun `a fresh database in PostgreSQL compatibility mode reaches v20 with channel_post_comments present`() {
        verifyFreshDatabase(postgresMode = true)
    }

    private fun verifyExistingV19Upgrade(postgresMode: Boolean) {
        connectDatabase(postgresMode = postgresMode)
        val upToV19 = DatabaseMigrations.all.takeWhile { it.version <= 19 }
        assertEquals((1..19).toList(), MigrationRunner(upToV19).run())
        transaction {
            TransactionManager.current().exec("DROP TABLE IF EXISTS channel_post_comments")
            assertFalse(tableExists("channel_post_comments"))
        }
        assertEquals(listOf(20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30), runDatabaseMigrations(), "既有 v19 库应补跑 v20/v21/v22/v23/v24/v25/v26/v27/v28/v29/v30")
        assertEquals(emptyList(), runDatabaseMigrations(), "v20/v21 迁移必须幂等")
        // 直接重跑 v20 apply()，验证 CREATE TABLE/INDEX IF NOT EXISTS 自身幂等。
        transaction {
            DatabaseMigrations.all.first { it.version == 20 }.apply()
            verifySchema()
        }
    }

    private fun verifyFreshDatabase(postgresMode: Boolean) {
        connectDatabase(postgresMode = postgresMode)
        assertEquals((1..30).toList(), runDatabaseMigrations())
        assertEquals(30, expectedMigrationVersion())
        assertEquals(30, appliedMigrationVersion())
        transaction { verifySchema() }
    }

    private fun verifySchema() {
        assertTrue(tableExists("channel_post_comments"))
        assertEquals(
            listOf("id", "channel_id", "post_id", "author_id", "content", "created_at", "deleted_at", "edited_at"),
            columnNames("channel_post_comments"),
        )
        assertTrue(indexExists("channel_post_comments", "idx_channel_post_comments_post_page"))
        assertEquals(
            listOf("channel_id", "post_id", "created_at", "id"),
            indexColumns("channel_post_comments", "idx_channel_post_comments_post_page"),
        )
        assertTrue(indexExists("channel_post_comments", "idx_channel_post_comments_author_time"))
        assertEquals(
            listOf("author_id", "created_at"),
            indexColumns("channel_post_comments", "idx_channel_post_comments_author_time"),
        )
    }

    private fun connectDatabase(postgresMode: Boolean) {
        val mode = if (postgresMode) ";MODE=PostgreSQL" else ""
        Database.connect(
            "jdbc:h2:mem:channel_post_comments_migration_${counter.incrementAndGet()}$mode;DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver",
            user = "sa",
            password = "",
        )
    }

    private fun tableExists(tableName: String): Boolean =
        TransactionManager.current().exec(
            "SELECT 1 FROM information_schema.tables WHERE LOWER(table_name) = '$tableName'",
        ) { result -> result.next() } == true

    private fun columnNames(tableName: String): List<String> =
        TransactionManager.current().exec(
            "SELECT LOWER(column_name) FROM information_schema.columns " +
                "WHERE LOWER(table_name) = '$tableName' ORDER BY ordinal_position",
        ) { result ->
            buildList {
                while (result.next()) add(result.getString(1))
            }
        }.orEmpty()

    private fun indexExists(tableName: String, indexName: String): Boolean =
        TransactionManager.current().exec(
            "SELECT 1 FROM information_schema.indexes " +
                "WHERE LOWER(table_name) = '$tableName' AND LOWER(index_name) = '$indexName'",
        ) { result -> result.next() } == true

    private fun indexColumns(tableName: String, indexName: String): List<String> =
        TransactionManager.current().exec(
            "SELECT LOWER(column_name) FROM information_schema.index_columns " +
                "WHERE LOWER(table_name) = '$tableName' AND LOWER(index_name) = '$indexName' " +
                "ORDER BY ordinal_position",
        ) { result ->
            buildList {
                while (result.next()) add(result.getString(1))
            }
        }.orEmpty()

    private companion object {
        val counter = AtomicInteger()
    }
}
