package com.maodouchat.server.db.migration

import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StoriesMigrationTest {

    @Test
    fun `an existing v22 database gains stories tables and indexes from v23`() {
        verifyExistingV22Upgrade(postgresMode = false)
    }

    @Test
    fun `v23 migration SQL is idempotent in PostgreSQL compatibility mode`() {
        verifyExistingV22Upgrade(postgresMode = true)
    }

    @Test
    fun `a fresh database reaches v23 with stories tables and indexes present`() {
        verifyFreshDatabase(postgresMode = false)
    }

    @Test
    fun `a fresh database in PostgreSQL compatibility mode reaches v23 with stories tables present`() {
        verifyFreshDatabase(postgresMode = true)
    }

    private fun verifyExistingV22Upgrade(postgresMode: Boolean) {
        connectDatabase(postgresMode = postgresMode)
        val upToV22 = DatabaseMigrations.all.takeWhile { it.version <= 22 }
        assertEquals((1..22).toList(), MigrationRunner(upToV22).run())
        transaction {
            TransactionManager.current().exec("DROP TABLE IF EXISTS story_views")
            TransactionManager.current().exec("DROP TABLE IF EXISTS story_close_friends")
            TransactionManager.current().exec("DROP TABLE IF EXISTS stories")
            assertFalse(tableExists("stories"))
            assertFalse(tableExists("story_views"))
            assertFalse(tableExists("story_close_friends"))
        }
        assertEquals(listOf(23, 24, 25), runDatabaseMigrations())
        assertEquals(emptyList(), runDatabaseMigrations())
        transaction {
            DatabaseMigrations.all.first { it.version == 23 }.apply()
            verifySchema()
        }
    }

    private fun verifyFreshDatabase(postgresMode: Boolean) {
        connectDatabase(postgresMode = postgresMode)
        assertEquals((1..25).toList(), runDatabaseMigrations())
        assertEquals(25, expectedMigrationVersion())
        assertEquals(25, appliedMigrationVersion())
        transaction { verifySchema() }
    }

    private fun verifySchema() {
        assertTrue(tableExists("stories"))
        assertEquals(
            listOf(
                "id",
                "author_id",
                "text",
                "caption",
                "background_preset_id",
                "privacy",
                "created_at",
                "expires_at",
            ),
            columnNames("stories"),
        )
        assertTrue(indexExists("stories", "idx_stories_expires_created"))
        assertEquals(
            listOf("expires_at", "created_at", "id"),
            indexColumns("stories", "idx_stories_expires_created"),
        )
        assertTrue(indexExists("stories", "idx_stories_author_expires"))
        assertEquals(
            listOf("author_id", "expires_at", "created_at"),
            indexColumns("stories", "idx_stories_author_expires"),
        )

        assertTrue(tableExists("story_views"))
        assertEquals(
            listOf("story_id", "viewer_id", "viewed_at"),
            columnNames("story_views"),
        )
        assertTrue(indexExists("story_views", "idx_story_views_viewer_viewed"))
        assertEquals(
            listOf("viewer_id", "viewed_at"),
            indexColumns("story_views", "idx_story_views_viewer_viewed"),
        )

        assertTrue(tableExists("story_close_friends"))
        assertEquals(
            listOf("owner_id", "friend_id", "updated_at"),
            columnNames("story_close_friends"),
        )
        assertTrue(indexExists("story_close_friends", "idx_story_close_friends_owner"))
        assertEquals(
            listOf("owner_id"),
            indexColumns("story_close_friends", "idx_story_close_friends_owner"),
        )
    }

    private fun connectDatabase(postgresMode: Boolean) {
        val mode = if (postgresMode) ";MODE=PostgreSQL" else ""
        Database.connect(
            "jdbc:h2:mem:stories_migration_${counter.incrementAndGet()}$mode;DB_CLOSE_DELAY=-1",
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
