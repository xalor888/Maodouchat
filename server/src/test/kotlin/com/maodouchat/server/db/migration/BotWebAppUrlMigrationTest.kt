package com.maodouchat.server.db.migration

import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** v22：既有 v21 库补 bot_apps.web_app_url（可空，既有 bot 为 NULL）；新库建表即含该列；H2/PG 兼容模式均幂等。 */
class BotWebAppUrlMigrationTest {

    @Test
    fun `an existing v21 database gains web_app_url defaulting to null from v22`() {
        verifyExistingV21Upgrade(postgresMode = false)
    }

    @Test
    fun `v22 migration SQL is idempotent in PostgreSQL compatibility mode`() {
        verifyExistingV21Upgrade(postgresMode = true)
    }

    @Test
    fun `a fresh database reaches v22 with web_app_url column present`() {
        verifyFreshDatabase(postgresMode = false)
    }

    @Test
    fun `a fresh database in PostgreSQL compatibility mode reaches v22 with web_app_url column present`() {
        verifyFreshDatabase(postgresMode = true)
    }

    private fun verifyExistingV21Upgrade(postgresMode: Boolean) {
        connectDatabase(postgresMode = postgresMode)
        val upToV21 = DatabaseMigrations.all.takeWhile { it.version <= 21 }
        assertEquals((1..21).toList(), MigrationRunner(upToV21).run())
        transaction {
            TransactionManager.current().exec("ALTER TABLE bot_apps DROP COLUMN web_app_url")
            assertFalse(columnExists("bot_apps", "web_app_url"))
            // **`name` 要加双引号**：Exposed 建表时把它写成了小写带引号的标识符
            // （`"name"`），裸 SQL 里写不带引号的 `name` 会被 H2 折成大写 `NAME` → 找不到列。
            // 第一版就是这么失败的，而 H2 的 DDL 自动提交 → 列已被 DROP 掉，Exposed 重试事务时
            // 报的却是 "WEB_APP_URL not found"，把真正的根因盖住了。
            TransactionManager.current().exec(
                "INSERT INTO bot_apps (id, owner_user_id, \"name\", username, description, token_hash, token_prefix, " +
                    "webhook_url, commands_json, enabled, created_at, updated_at) " +
                    "VALUES ('bot_legacy', 'u1', 'Legacy Bot', 'legacy_bot', NULL, 'hash', 'mdc_', NULL, NULL, TRUE, 1, 1)",
            )
        }
        assertEquals(listOf(22, 23, 24, 25, 26, 27, 28, 29, 30), runDatabaseMigrations(), "既有 v21 库应补跑 v22/v23/v24/v25/v26/v27/v28/v29/v30")
        assertEquals(emptyList(), runDatabaseMigrations(), "v22 迁移必须幂等")
        transaction {
            assertTrue(columnExists("bot_apps", "web_app_url"))
            assertEquals("YES", isNullable("bot_apps", "web_app_url"))
            assertNull(readWebAppUrl("bot_legacy"), "既有 bot 升级后 web_app_url 应为 NULL")
            // 写入非空 URL 后直接重跑 v22 apply()，验证 ADD COLUMN IF NOT EXISTS 自身幂等且不覆盖数据。
            TransactionManager.current().exec(
                "UPDATE bot_apps SET web_app_url = 'https://mini.example.com/app' WHERE id = 'bot_legacy'",
            )
            DatabaseMigrations.all.first { it.version == 22 }.apply()
            assertEquals("https://mini.example.com/app", readWebAppUrl("bot_legacy"))
        }
    }

    private fun verifyFreshDatabase(postgresMode: Boolean) {
        connectDatabase(postgresMode = postgresMode)
        assertEquals((1..30).toList(), runDatabaseMigrations())
        assertEquals(30, expectedMigrationVersion())
        assertEquals(30, appliedMigrationVersion())
        transaction { assertTrue(columnExists("bot_apps", "web_app_url")) }
    }

    private fun connectDatabase(postgresMode: Boolean) {
        val mode = if (postgresMode) ";MODE=PostgreSQL" else ""
        Database.connect(
            "jdbc:h2:mem:bot_web_app_url_${System.nanoTime()}$mode;DB_CLOSE_DELAY=-1",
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

    private fun isNullable(tableName: String, columnName: String): String? =
        TransactionManager.current().exec(
            "SELECT is_nullable FROM information_schema.columns " +
                "WHERE LOWER(table_name) = '$tableName' AND LOWER(column_name) = '$columnName'",
        ) { result ->
            buildList {
                if (result.next()) add(result.getString(1))
            }
        }.orEmpty().firstOrNull()

    private fun readWebAppUrl(botId: String): String? =
        TransactionManager.current().exec(
            "SELECT web_app_url FROM bot_apps WHERE id = '$botId'",
        ) { result ->
            buildList<String?> {
                if (result.next()) {
                    val value = result.getString(1)
                    add(if (result.wasNull()) null else value)
                }
            }
        }.orEmpty().firstOrNull()
}
