package com.maodouchat.server.db.migration

import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChatTopicsMigrationTest {

    @Test
    fun `an existing v23 database gains chat_topics tables and indexes from v24`() {
        verifyExistingV23Upgrade(postgresMode = false)
    }

    @Test
    fun `v24 migration SQL is idempotent in PostgreSQL compatibility mode`() {
        verifyExistingV23Upgrade(postgresMode = true)
    }

    @Test
    fun `a fresh database reaches v24 with chat_topics tables and indexes present`() {
        verifyFreshDatabase(postgresMode = false)
    }

    @Test
    fun `a fresh database in PostgreSQL compatibility mode reaches v24 with chat_topics tables present`() {
        verifyFreshDatabase(postgresMode = true)
    }

    private fun verifyExistingV23Upgrade(postgresMode: Boolean) {
        connectDatabase(postgresMode = postgresMode)
        val upToV23 = DatabaseMigrations.all.takeWhile { it.version <= 23 }
        assertEquals((1..23).toList(), MigrationRunner(upToV23).run())
        transaction {
            TransactionManager.current().exec("DROP TABLE IF EXISTS chat_topic_messages")
            TransactionManager.current().exec("DROP TABLE IF EXISTS chat_topics")
            assertFalse(tableExists("chat_topics"))
            assertFalse(tableExists("chat_topic_messages"))
        }
        assertEquals(listOf(24, 25, 26, 27, 28, 29, 30), runDatabaseMigrations())
        assertEquals(emptyList(), runDatabaseMigrations())
        transaction {
            DatabaseMigrations.all.first { it.version == 24 }.apply()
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
        assertTrue(tableExists("chat_topics"))
        assertEquals(
            listOf(
                "id",
                "chat_id",
                "title",
                "title_normalized",
                "icon_emoji",
                "is_pinned",
                "is_closed",
                "created_by",
                "created_at",
                "updated_at",
            ),
            columnNames("chat_topics"),
        )
        assertTrue(indexExists("chat_topics", "uidx_chat_topics_chat_title"))
        assertEquals(
            listOf("chat_id", "title_normalized"),
            indexColumns("chat_topics", "uidx_chat_topics_chat_title"),
        )
        assertTrue(indexExists("chat_topics", "idx_chat_topics_chat_sort"))
        assertEquals(
            listOf("chat_id", "is_pinned", "updated_at", "id"),
            indexColumns("chat_topics", "idx_chat_topics_chat_sort"),
        )

        assertTrue(tableExists("chat_topic_messages"))
        assertEquals(
            listOf("chat_id", "message_id", "topic_id", "assigned_by", "assigned_at"),
            columnNames("chat_topic_messages"),
        )
        assertTrue(indexExists("chat_topic_messages", "idx_chat_topic_messages_topic"))
        assertEquals(
            listOf("chat_id", "topic_id", "assigned_at", "message_id"),
            indexColumns("chat_topic_messages", "idx_chat_topic_messages_topic"),
        )
        assertTrue(indexExists("chat_topic_messages", "idx_chat_topic_messages_message"))
        assertEquals(
            listOf("message_id"),
            indexColumns("chat_topic_messages", "idx_chat_topic_messages_message"),
        )
    }

    private fun connectDatabase(postgresMode: Boolean) {
        val mode = if (postgresMode) ";MODE=PostgreSQL" else ""
        Database.connect(
            "jdbc:h2:mem:chat_topics_migration_${counter.incrementAndGet()}$mode;DB_CLOSE_DELAY=-1",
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
