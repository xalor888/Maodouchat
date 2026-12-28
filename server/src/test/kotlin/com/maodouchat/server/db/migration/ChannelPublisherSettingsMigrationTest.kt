package com.maodouchat.server.db.migration

import com.maodouchat.server.db.ChannelPublisherSettingsTable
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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChannelPublisherSettingsMigrationTest {

    @Test
    fun `an existing v28 database gains channel_publisher_settings table and index`() {
        verifyExistingV28Upgrade(postgresMode = false)
    }

    @Test
    fun `v29 migration SQL is idempotent in PostgreSQL compatibility mode`() {
        verifyExistingV28Upgrade(postgresMode = true)
    }

    @Test
    fun `a fresh database reaches v29 with channel_publisher_settings present`() {
        connectDatabase(postgresMode = false)
        assertEquals((1..30).toList(), runDatabaseMigrations())
        assertEquals(30, expectedMigrationVersion())
        assertEquals(30, appliedMigrationVersion())
        verifyTableAndConstraints()
    }

    private fun verifyExistingV28Upgrade(postgresMode: Boolean) {
        connectDatabase(postgresMode = postgresMode)
        val upToV28 = DatabaseMigrations.all.takeWhile { it.version <= 28 }
        assertEquals((1..28).toList(), MigrationRunner(upToV28).run())
        transaction {
            TransactionManager.current().exec("DROP TABLE IF EXISTS channel_publisher_settings")
            assertFalse(tableExists("channel_publisher_settings"))
        }
        assertEquals(listOf(29, 30), runDatabaseMigrations())
        assertEquals(emptyList(), runDatabaseMigrations())
        transaction {
            DatabaseMigrations.all.first { it.version == 29 }.apply()
        }
        verifyTableAndConstraints()
    }

    private fun verifyTableAndConstraints() {
        transaction {
            assertTrue(tableExists("channel_publisher_settings"))
            assertTrue(indexExists("channel_publisher_settings", "idx_channel_publisher_settings_user_updated"))
            ChannelPublisherSettingsTable.insert {
                it[channelId] = "ch_1"
                it[userId] = "u_1"
                it[signMessages] = true
                it[includeCustomTitle] = false
                it[version] = 1L
                it[updatedAt] = 100L
            }
            ChannelPublisherSettingsTable.insert {
                it[channelId] = "ch_1"
                it[userId] = "u_2"
                it[signMessages] = false
                it[includeCustomTitle] = true
                it[version] = 1L
                it[updatedAt] = 101L
            }
            assertEquals(2L, ChannelPublisherSettingsTable.selectAll().count())
        }
        assertFailsWith<ExposedSQLException> {
            transaction {
                ChannelPublisherSettingsTable.insert {
                    it[channelId] = "ch_1"
                    it[userId] = "u_1"
                    it[signMessages] = false
                    it[includeCustomTitle] = true
                    it[version] = 2L
                    it[updatedAt] = 102L
                }
            }
        }
    }

    private fun connectDatabase(postgresMode: Boolean) {
        val mode = if (postgresMode) ";MODE=PostgreSQL" else ""
        Database.connect(
            "jdbc:h2:mem:channel_publisher_settings_mig_${counter.incrementAndGet()}$mode;DB_CLOSE_DELAY=-1",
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
