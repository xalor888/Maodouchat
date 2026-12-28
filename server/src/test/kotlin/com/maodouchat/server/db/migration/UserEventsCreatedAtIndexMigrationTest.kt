package com.maodouchat.server.db.migration

import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** v18：既有 v17 库补 user_events (created_at, id) 索引；新库建表即含该索引；H2/PG 兼容模式均幂等。 */
class UserEventsCreatedAtIndexMigrationTest {

    @Test
    fun `an existing v17 database gains idx_user_events_created_at from v18`() {
        verifyExistingV17Upgrade(postgresMode = false)
    }

    @Test
    fun `v18 migration SQL is idempotent in PostgreSQL compatibility mode`() {
        verifyExistingV17Upgrade(postgresMode = true)
    }

    @Test
    fun `a fresh database reaches v18 with idx_user_events_created_at present`() {
        verifyFreshDatabase(postgresMode = false)
    }

    @Test
    fun `a fresh database in PostgreSQL compatibility mode reaches v18 with idx_user_events_created_at present`() {
        verifyFreshDatabase(postgresMode = true)
    }

    private fun verifyExistingV17Upgrade(postgresMode: Boolean) {
        connectDatabase(postgresMode = postgresMode)
        val upToV17 = DatabaseMigrations.all.takeWhile { it.version <= 17 }
        assertEquals((1..17).toList(), MigrationRunner(upToV17).run())
        transaction {
            TransactionManager.current().exec("DROP INDEX IF EXISTS idx_user_events_created_at")
            assertFalse(
                indexExists("user_events", "idx_user_events_created_at"),
                "模拟既有 v17 库：升级前不应存在 idx_user_events_created_at",
            )
        }
        assertEquals(listOf(18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30), runDatabaseMigrations(), "既有 v17 库应补跑 v18/v19/v20/v21/v22/v23/v24/v25/v26/v27/v28/v29/v30")
        assertEquals(emptyList(), runDatabaseMigrations(), "v18/v19/v20/v21 迁移必须幂等")
        // 直接重跑 v18 apply()，验证 CREATE INDEX IF NOT EXISTS 自身幂等。
        transaction {
            DatabaseMigrations.all.first { it.version == 18 }.apply()
            assertTrue(indexExists("user_events", "idx_user_events_created_at"))
            assertEquals(
                listOf("created_at", "id"),
                indexColumns("user_events", "idx_user_events_created_at"),
                "索引列顺序必须为 (created_at, id)",
            )
        }
    }

    private fun verifyFreshDatabase(postgresMode: Boolean) {
        connectDatabase(postgresMode = postgresMode)
        assertEquals((1..30).toList(), runDatabaseMigrations())
        assertEquals(30, expectedMigrationVersion())
        assertEquals(30, appliedMigrationVersion())
        transaction {
            assertTrue(indexExists("user_events", "idx_user_events_created_at"))
            assertEquals(
                listOf("created_at", "id"),
                indexColumns("user_events", "idx_user_events_created_at"),
                "新库建表索引列顺序必须为 (created_at, id)",
            )
        }
    }

    private fun connectDatabase(postgresMode: Boolean) {
        val mode = if (postgresMode) ";MODE=PostgreSQL" else ""
        Database.connect(
            "jdbc:h2:mem:user_events_created_at_index_migration_${counter.incrementAndGet()}$mode;DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver",
            user = "sa",
            password = "",
        )
    }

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

    companion object {
        private val counter = AtomicInteger()
    }
}
