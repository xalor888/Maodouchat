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

    @Test
    fun `an existing v25 database gains media columns and unique index from v26 while preserving text stories`() {
        verifyExistingV25Upgrade(postgresMode = false)
    }

    @Test
    fun `v26 migration SQL is idempotent in PostgreSQL compatibility mode`() {
        verifyExistingV25Upgrade(postgresMode = true)
    }

    @Test
    fun `an existing v26 database gains story_reactions table and indexes from v27`() {
        verifyExistingV26Upgrade(postgresMode = false)
    }

    @Test
    fun `v27 migration SQL is idempotent in PostgreSQL compatibility mode`() {
        verifyExistingV26Upgrade(postgresMode = true)
    }

    private fun verifyExistingV22Upgrade(postgresMode: Boolean) {
        connectDatabase(postgresMode = postgresMode)
        val upToV22 = DatabaseMigrations.all.takeWhile { it.version <= 22 }
        assertEquals((1..22).toList(), MigrationRunner(upToV22).run())
        transaction {
            TransactionManager.current().exec("DROP TABLE IF EXISTS story_reactions")
            TransactionManager.current().exec("DROP TABLE IF EXISTS story_views")
            TransactionManager.current().exec("DROP TABLE IF EXISTS story_close_friends")
            TransactionManager.current().exec("DROP TABLE IF EXISTS stories")
            assertFalse(tableExists("stories"))
            assertFalse(tableExists("story_views"))
            assertFalse(tableExists("story_reactions"))
            assertFalse(tableExists("story_close_friends"))
        }
        assertEquals(listOf(23, 24, 25, 26, 27, 28, 29, 30), runDatabaseMigrations())
        assertEquals(emptyList(), runDatabaseMigrations())
        transaction {
            DatabaseMigrations.all.first { it.version == 23 }.apply()
            DatabaseMigrations.all.first { it.version == 26 }.apply()
            DatabaseMigrations.all.first { it.version == 27 }.apply()
            verifySchema()
        }
    }

    private fun verifyExistingV25Upgrade(postgresMode: Boolean) {
        connectDatabase(postgresMode = postgresMode)
        val upToV25 = DatabaseMigrations.all.takeWhile { it.version <= 25 }
        assertEquals((1..25).toList(), MigrationRunner(upToV25).run())
        transaction {
            TransactionManager.current().exec("DROP TABLE IF EXISTS story_reactions")
            TransactionManager.current().exec("DROP INDEX IF EXISTS uidx_stories_media_filename")
            TransactionManager.current().exec("ALTER TABLE stories DROP COLUMN IF EXISTS media_type")
            TransactionManager.current().exec("ALTER TABLE stories DROP COLUMN IF EXISTS media_url")
            TransactionManager.current().exec("ALTER TABLE stories DROP COLUMN IF EXISTS media_filename")
            TransactionManager.current().exec("ALTER TABLE stories DROP COLUMN IF EXISTS media_width")
            TransactionManager.current().exec("ALTER TABLE stories DROP COLUMN IF EXISTS media_height")
            TransactionManager.current().exec(
                """
                INSERT INTO stories (id, author_id, text, caption, background_preset_id, privacy, created_at, expires_at)
                VALUES ('legacy_1', 'u1', 'Old text story', 'cap', 'ocean', 'CONTACTS', 100, 999999)
                """.trimIndent(),
            )
            assertFalse("media_url" in columnNames("stories"))
        }
        assertEquals(listOf(26, 27, 28, 29, 30), runDatabaseMigrations())
        assertEquals(emptyList(), runDatabaseMigrations())
        transaction {
            DatabaseMigrations.all.first { it.version == 26 }.apply()
            DatabaseMigrations.all.first { it.version == 27 }.apply()
            verifySchema()
            TransactionManager.current().exec(
                """
                INSERT INTO stories (id, author_id, text, caption, background_preset_id, privacy, created_at, expires_at)
                VALUES ('legacy_2', 'u2', 'Second text story', '', 'sunset', 'EVERYONE', 101, 999999)
                """.trimIndent(),
            )
            val keptCount = TransactionManager.current().exec(
                "SELECT COUNT(*) FROM stories WHERE id IN ('legacy_1', 'legacy_2') AND media_filename IS NULL",
            ) { rs ->
                rs.next()
                rs.getInt(1)
            }
            assertEquals(2, keptCount)
            TransactionManager.current().exec(
                """
                INSERT INTO stories (id, author_id, text, caption, background_preset_id, privacy, media_type, media_url, media_filename, media_width, media_height, created_at, expires_at)
                VALUES ('img_1', 'u1', '', '', 'ocean', 'CONTACTS', 'IMAGE', 'http://localhost/api/files/story-image/story_u1_abcd1234.jpg', 'story_u1_abcd1234.jpg', 800, 600, 102, 999999)
                """.trimIndent(),
            )
            val duplicateFailed = runCatching {
                TransactionManager.current().exec(
                    """
                    INSERT INTO stories (id, author_id, text, caption, background_preset_id, privacy, media_type, media_url, media_filename, media_width, media_height, created_at, expires_at)
                    VALUES ('img_2', 'u1', '', '', 'ocean', 'CONTACTS', 'IMAGE', 'http://localhost/api/files/story-image/story_u1_abcd1234.jpg', 'story_u1_abcd1234.jpg', 800, 600, 103, 999999)
                    """.trimIndent(),
                )
            }.isFailure
            assertTrue(duplicateFailed)
        }
    }

    private fun verifyExistingV26Upgrade(postgresMode: Boolean) {
        connectDatabase(postgresMode = postgresMode)
        val upToV26 = DatabaseMigrations.all.takeWhile { it.version <= 26 }
        assertEquals((1..26).toList(), MigrationRunner(upToV26).run())
        transaction {
            TransactionManager.current().exec("DROP TABLE IF EXISTS story_reactions")
            TransactionManager.current().exec(
                """
                INSERT INTO stories (id, author_id, text, caption, background_preset_id, privacy, created_at, expires_at)
                VALUES ('keep_1', 'u1', 'Keep story', '', 'ocean', 'CONTACTS', 100, 999999)
                """.trimIndent(),
            )
            assertFalse(tableExists("story_reactions"))
        }
        assertEquals(listOf(27, 28, 29, 30), runDatabaseMigrations())
        assertEquals(emptyList(), runDatabaseMigrations())
        transaction {
            DatabaseMigrations.all.first { it.version == 27 }.apply()
            verifySchema()
            TransactionManager.current().exec(
                """
                INSERT INTO story_reactions (story_id, viewer_id, emoji, reacted_at)
                VALUES ('keep_1', 'u2', '🔥', 200)
                """.trimIndent(),
            )
            val kept = TransactionManager.current().exec(
                "SELECT COUNT(*) FROM story_reactions WHERE story_id = 'keep_1' AND viewer_id = 'u2'",
            ) { rs ->
                rs.next()
                rs.getInt(1)
            }
            assertEquals(1, kept)
        }
    }

    @Test
    fun `an existing v29 database gains media_duration_ms column idempotently`() {
        connectDatabase(postgresMode = true)
        val upToV29 = DatabaseMigrations.all.takeWhile { it.version <= 29 }
        assertEquals((1..29).toList(), MigrationRunner(upToV29).run())
        transaction {
            TransactionManager.current().exec("ALTER TABLE stories DROP COLUMN IF EXISTS media_duration_ms")
            TransactionManager.current().exec(
                """
                INSERT INTO stories (id, author_id, text, caption, background_preset_id, privacy, created_at, expires_at)
                VALUES ('voice_keep_1', 'u1', 'Keep voice story', '', 'ocean', 'CONTACTS', 100, 999999)
                """.trimIndent(),
            )
            assertFalse("media_duration_ms" in columnNames("stories"))
        }
        assertEquals(listOf(30), runDatabaseMigrations())
        assertEquals(emptyList(), runDatabaseMigrations())
        transaction {
            DatabaseMigrations.all.first { it.version == 30 }.apply()
            verifySchema()
            val kept = TransactionManager.current().exec(
                "SELECT COUNT(*) FROM stories WHERE id = 'voice_keep_1'",
            ) { rs ->
                rs.next()
                rs.getInt(1)
            }
            assertEquals(1, kept)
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
        assertTrue(tableExists("stories"))
        assertEquals(
            setOf(
                "id",
                "author_id",
                "text",
                "caption",
                "background_preset_id",
                "privacy",
                "media_type",
                "media_url",
                "media_filename",
                "media_width",
                "media_height",
                "media_duration_ms",
                "created_at",
                "expires_at",
            ),
            columnNames("stories").toSet(),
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
        assertTrue(indexExists("stories", "uidx_stories_media_filename"))
        assertEquals(
            listOf("media_filename"),
            indexColumns("stories", "uidx_stories_media_filename"),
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

        assertTrue(tableExists("story_reactions"))
        assertEquals(
            listOf("story_id", "viewer_id", "emoji", "reacted_at"),
            columnNames("story_reactions"),
        )
        assertTrue(indexExists("story_reactions", "idx_story_reactions_story_reacted"))
        assertEquals(
            listOf("story_id", "reacted_at", "viewer_id"),
            indexColumns("story_reactions", "idx_story_reactions_story_reacted"),
        )
        assertTrue(indexExists("story_reactions", "idx_story_reactions_viewer_reacted"))
        assertEquals(
            listOf("viewer_id", "reacted_at"),
            indexColumns("story_reactions", "idx_story_reactions_viewer_reacted"),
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
