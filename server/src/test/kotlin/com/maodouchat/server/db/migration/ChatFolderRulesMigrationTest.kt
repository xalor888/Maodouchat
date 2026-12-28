package com.maodouchat.server.db.migration

import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatFolderRulesMigrationTest {

    @Test
    fun `an existing v27 database gains rule columns defaulting to null and zero`() {
        verifyExistingV27Upgrade(postgresMode = false)
    }

    @Test
    fun `v28 migration SQL is idempotent in PostgreSQL compatibility mode`() {
        verifyExistingV27Upgrade(postgresMode = true)
    }

    @Test
    fun `a fresh database reaches v28 with chat folder rule columns present`() {
        verifyFreshDatabase(postgresMode = false)
    }

    @Test
    fun `a fresh database in PostgreSQL compatibility mode reaches v28 with rule columns present`() {
        verifyFreshDatabase(postgresMode = true)
    }

    private fun verifyExistingV27Upgrade(postgresMode: Boolean) {
        connectDatabase(postgresMode = postgresMode)
        val upToV27 = DatabaseMigrations.all.takeWhile { it.version <= 27 }
        assertEquals((1..27).toList(), MigrationRunner(upToV27).run())
        transaction {
            TransactionManager.current().exec("ALTER TABLE chat_folders DROP COLUMN rule_json")
            TransactionManager.current().exec("ALTER TABLE chat_folders DROP COLUMN rule_updated_at")
        }
        transaction {
            assertFalse(columnExists("chat_folders", "rule_json"))
            assertFalse(columnExists("chat_folders", "rule_updated_at"))
            TransactionManager.current().exec(
                "INSERT INTO users (id, \"name\", email, password_hash, status) " +
                    "VALUES ('u_folder', 'Folder User', 'folder@example.com', 'hash', '')",
            )
            TransactionManager.current().exec(
                "INSERT INTO chat_folders (user_id, folder_id, \"name\", sort_order, chat_ids_json, updated_at) " +
                    "VALUES ('u_folder', 'f_legacy', 'Work', 0, '[\"c1\"]', 10)",
            )
        }
        assertEquals(listOf(28, 29, 30), runDatabaseMigrations())
        assertEquals(emptyList(), runDatabaseMigrations())
        transaction {
            assertTrue(columnExists("chat_folders", "rule_json"))
            assertTrue(columnExists("chat_folders", "rule_updated_at"))
            assertNull(readRuleJson("u_folder", "f_legacy"))
            assertEquals(0L, readRuleUpdatedAt("u_folder", "f_legacy"))
            TransactionManager.current().exec(
                "UPDATE chat_folders SET rule_json = '{\"includeGroups\":true}', rule_updated_at = 99 " +
                    "WHERE user_id = 'u_folder' AND folder_id = 'f_legacy'",
            )
            DatabaseMigrations.all.first { it.version == 28 }.apply()
            assertEquals("{\"includeGroups\":true}", readRuleJson("u_folder", "f_legacy"))
            assertEquals(99L, readRuleUpdatedAt("u_folder", "f_legacy"))
        }
    }

    private fun verifyFreshDatabase(postgresMode: Boolean) {
        connectDatabase(postgresMode = postgresMode)
        assertEquals((1..30).toList(), runDatabaseMigrations())
        assertEquals(30, expectedMigrationVersion())
        assertEquals(30, appliedMigrationVersion())
        transaction {
            assertTrue(columnExists("chat_folders", "rule_json"))
            assertTrue(columnExists("chat_folders", "rule_updated_at"))
        }
    }

    private fun connectDatabase(postgresMode: Boolean) {
        val mode = if (postgresMode) ";MODE=PostgreSQL" else ""
        Database.connect(
            "jdbc:h2:mem:chat_folder_rules_${System.nanoTime()}$mode;DB_CLOSE_DELAY=-1",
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

    private fun readRuleJson(userId: String, folderId: String): String? =
        TransactionManager.current().exec(
            "SELECT rule_json FROM chat_folders WHERE user_id = '$userId' AND folder_id = '$folderId'",
        ) { result ->
            buildList<String?> {
                if (result.next()) {
                    val value = result.getString(1)
                    add(if (result.wasNull()) null else value)
                }
            }
        }.orEmpty().firstOrNull()

    private fun readRuleUpdatedAt(userId: String, folderId: String): Long? =
        TransactionManager.current().exec(
            "SELECT rule_updated_at FROM chat_folders WHERE user_id = '$userId' AND folder_id = '$folderId'",
        ) { result ->
            buildList {
                if (result.next()) add(result.getLong(1))
            }
        }.orEmpty().firstOrNull()
}
