package com.maodouchat.server.db.migration

import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** v21：既有 v20 库补 channel_post_comments.edited_at 列（可空，既有行为 NULL）；新库建表即含该列；H2/PG 兼容模式均幂等。 */
class ChannelPostCommentEditedAtMigrationTest {

    @Test
    fun `an existing v20 database gains edited_at defaulting to null from v21`() {
        verifyExistingV20Upgrade(postgresMode = false)
    }

    @Test
    fun `v21 migration SQL is idempotent in PostgreSQL compatibility mode`() {
        verifyExistingV20Upgrade(postgresMode = true)
    }

    @Test
    fun `a fresh database reaches v22 with edited_at column present`() {
        verifyFreshDatabase(postgresMode = false)
    }

    @Test
    fun `a fresh database in PostgreSQL compatibility mode reaches v22 with edited_at column present`() {
        verifyFreshDatabase(postgresMode = true)
    }

    private fun verifyExistingV20Upgrade(postgresMode: Boolean) {
        connectDatabase(postgresMode = postgresMode)
        val upToV20 = DatabaseMigrations.all.takeWhile { it.version <= 20 }
        assertEquals((1..20).toList(), MigrationRunner(upToV20).run())
        transaction {
            TransactionManager.current().exec("ALTER TABLE channel_post_comments DROP COLUMN edited_at")
            assertFalse(columnExists("channel_post_comments", "edited_at"))
            TransactionManager.current().exec(
                "INSERT INTO channel_post_comments (id, channel_id, post_id, author_id, content, created_at, deleted_at) " +
                    "VALUES ('cmt_legacy', 'ch_1', 'post_1', 'u_1', 'legacy comment', 1700000000000, NULL)",
            )
        }
        assertEquals(listOf(21, 22, 23, 24, 25, 26, 27, 28, 29, 30), runDatabaseMigrations(), "既有 v20 库应补跑 v21/v22/v23/v24/v25/v26/v27/v28/v29/v30")
        assertEquals(emptyList(), runDatabaseMigrations(), "v21 迁移必须幂等")
        transaction {
            verifyColumns()
            assertNull(readEditedAt("cmt_legacy"), "既有评论升级后 edited_at 应为 NULL")
            // 写入非空编辑时间后直接重跑 v21 apply()，验证 ADD COLUMN IF NOT EXISTS 自身幂等且不覆盖数据。
            TransactionManager.current().exec(
                "UPDATE channel_post_comments SET edited_at = 1700000001234 WHERE id = 'cmt_legacy'",
            )
            DatabaseMigrations.all.first { it.version == 21 }.apply()
            verifyColumns()
            assertEquals(1700000001234L, readEditedAt("cmt_legacy"))
        }
    }

    private fun verifyFreshDatabase(postgresMode: Boolean) {
        connectDatabase(postgresMode = postgresMode)
        assertEquals((1..30).toList(), runDatabaseMigrations())
        assertEquals(30, expectedMigrationVersion())
        assertEquals(30, appliedMigrationVersion())
        transaction { verifyColumns() }
    }

    private fun verifyColumns() {
        assertTrue(columnExists("channel_post_comments", "edited_at"))
        assertEquals(
            listOf("id", "channel_id", "post_id", "author_id", "content", "created_at", "deleted_at", "edited_at"),
            columnNames("channel_post_comments"),
        )
        assertEquals("YES", isNullable("channel_post_comments", "edited_at"))
    }

    private fun connectDatabase(postgresMode: Boolean) {
        val mode = if (postgresMode) ";MODE=PostgreSQL" else ""
        Database.connect(
            "jdbc:h2:mem:channel_post_comment_edited_at_${counter.incrementAndGet()}$mode;DB_CLOSE_DELAY=-1",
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

    private fun columnNames(tableName: String): List<String> =
        TransactionManager.current().exec(
            "SELECT LOWER(column_name) FROM information_schema.columns " +
                "WHERE LOWER(table_name) = '$tableName' ORDER BY ordinal_position",
        ) { result ->
            buildList {
                while (result.next()) add(result.getString(1))
            }
        }.orEmpty()

    private fun isNullable(tableName: String, columnName: String): String? =
        TransactionManager.current().exec(
            "SELECT is_nullable FROM information_schema.columns " +
                "WHERE LOWER(table_name) = '$tableName' AND LOWER(column_name) = '$columnName'",
        ) { result ->
            buildList {
                if (result.next()) add(result.getString(1))
            }
        }.orEmpty().firstOrNull()

    private fun readEditedAt(commentId: String): Long? =
        TransactionManager.current().exec(
            "SELECT edited_at FROM channel_post_comments WHERE id = '$commentId'",
        ) { result ->
            buildList<Long?> {
                if (result.next()) {
                    val value = result.getLong(1)
                    add(if (result.wasNull()) null else value)
                }
            }
        }.orEmpty().firstOrNull()

    private companion object {
        val counter = AtomicInteger()
    }
}
