package com.maodouchat.server.db.migration

import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** v19：既有 v18 库补 channel_discussion_links 表；新库建表即含该表；H2/PG 兼容模式均幂等。 */
class ChannelDiscussionLinksMigrationTest {

    @Test
    fun `an existing v18 database gains channel_discussion_links from v19`() {
        verifyExistingV18Upgrade(postgresMode = false)
    }

    @Test
    fun `v19 migration SQL is idempotent in PostgreSQL compatibility mode`() {
        verifyExistingV18Upgrade(postgresMode = true)
    }

    @Test
    fun `a fresh database reaches v19 with channel_discussion_links present`() {
        verifyFreshDatabase(postgresMode = false)
    }

    @Test
    fun `a fresh database in PostgreSQL compatibility mode reaches v19 with channel_discussion_links present`() {
        verifyFreshDatabase(postgresMode = true)
    }

    private fun verifyExistingV18Upgrade(postgresMode: Boolean) {
        connectDatabase(postgresMode = postgresMode)
        val upToV18 = DatabaseMigrations.all.takeWhile { it.version <= 18 }
        assertEquals((1..18).toList(), MigrationRunner(upToV18).run())
        transaction {
            TransactionManager.current().exec("DROP TABLE IF EXISTS channel_discussion_links")
            assertFalse(tableExists("channel_discussion_links"))
        }
        assertEquals(listOf(19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30), runDatabaseMigrations(), "既有 v18 库应补跑 v19/v20/v21/v22/v23/v24/v25/v26/v27/v28/v29/v30")
        assertEquals(emptyList(), runDatabaseMigrations(), "v19/v20/v21 迁移必须幂等")
        // 直接重跑 v19 apply()，验证 CREATE TABLE IF NOT EXISTS 自身幂等。
        transaction {
            DatabaseMigrations.all.first { it.version == 19 }.apply()
            assertTrue(tableExists("channel_discussion_links"))
            assertEquals(
                listOf("channel_id", "group_id", "bound_by", "bound_at"),
                columnNames("channel_discussion_links"),
            )
        }
    }

    private fun verifyFreshDatabase(postgresMode: Boolean) {
        connectDatabase(postgresMode = postgresMode)
        assertEquals((1..30).toList(), runDatabaseMigrations())
        assertEquals(30, expectedMigrationVersion())
        assertEquals(30, appliedMigrationVersion())
        transaction {
            assertTrue(tableExists("channel_discussion_links"))
            assertEquals(
                listOf("channel_id", "group_id", "bound_by", "bound_at"),
                columnNames("channel_discussion_links"),
            )
        }
    }

    private fun connectDatabase(postgresMode: Boolean) {
        val mode = if (postgresMode) ";MODE=PostgreSQL" else ""
        Database.connect(
            "jdbc:h2:mem:channel_discussion_links_migration_${counter.incrementAndGet()}$mode;DB_CLOSE_DELAY=-1",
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

    private companion object {
        val counter = AtomicInteger()
    }
}
