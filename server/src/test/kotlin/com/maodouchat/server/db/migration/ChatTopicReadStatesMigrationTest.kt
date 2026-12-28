package com.maodouchat.server.db.migration

import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChatTopicReadStatesMigrationTest {

    @Test
    fun `an existing v24 database gains chat_topic_read_states table and indexes from v25`() {
        verifyExistingV24Upgrade(postgresMode = false)
    }

    @Test
    fun `v25 migration SQL is idempotent in PostgreSQL compatibility mode`() {
        verifyExistingV24Upgrade(postgresMode = true)
    }

    @Test
    fun `a fresh database reaches v25 with chat_topic_read_states table and indexes present`() {
        verifyFreshDatabase(postgresMode = false)
    }

    @Test
    fun `a fresh database in PostgreSQL compatibility mode reaches v25 with chat_topic_read_states present`() {
        verifyFreshDatabase(postgresMode = true)
    }

    private fun verifyExistingV24Upgrade(postgresMode: Boolean) {
        connectDatabase(postgresMode = postgresMode)
        val upToV24 = DatabaseMigrations.all.takeWhile { it.version <= 24 }
        assertEquals((1..24).toList(), MigrationRunner(upToV24).run())
        transaction {
            TransactionManager.current().exec("DROP TABLE IF EXISTS chat_topic_read_states")
            assertFalse(tableExists("chat_topic_read_states"))
        }
        assertEquals(listOf(25, 26, 27, 28, 29, 30), runDatabaseMigrations())
        assertEquals(emptyList(), runDatabaseMigrations())
        transaction {
            DatabaseMigrations.all.first { it.version == 25 }.apply()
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
        assertTrue(tableExists("chat_topic_read_states"))
        assertEquals(
            listOf(
                "chat_id",
                "topic_id",
                "user_id",
                "last_read_message_id",
                "last_read_timestamp",
                "marked_unread",
                "updated_at",
            ),
            columnNames("chat_topic_read_states"),
        )
        assertTrue(indexExists("chat_topic_read_states", "idx_chat_topic_read_states_user_chat"))
        assertEquals(
            listOf("user_id", "chat_id"),
            indexColumns("chat_topic_read_states", "idx_chat_topic_read_states_user_chat"),
        )
        assertTrue(indexExists("chat_topic_read_states", "idx_chat_topic_read_states_chat_topic"))
        assertEquals(
            listOf("chat_id", "topic_id"),
            indexColumns("chat_topic_read_states", "idx_chat_topic_read_states_chat_topic"),
        )
    }

    private fun connectDatabase(postgresMode: Boolean) {
        val mode = if (postgresMode) ";MODE=PostgreSQL" else ""
        Database.connect(
            "jdbc:h2:mem:chat_topic_read_states_migration_${counter.incrementAndGet()}$mode;DB_CLOSE_DELAY=-1",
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
