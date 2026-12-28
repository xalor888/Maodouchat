package com.maodouchat.server.db.migration

import com.maodouchat.server.db.AuthSessions
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 既有生产库（`schema_migrations` 已到 v6）必须由 v7 补上
 * `auth_sessions.identity_mismatch_count`。
 *
 * 为什么要专门测这一条：
 * - 生产启动只跑 `runDatabaseMigrations()`，不再单独建表；
 * - `SchemaUtils.createMissingTablesAndColumns` 只在 migration v1 里被调用，而
 *   `MigrationRunner` 跳过已应用版本 → 既有库不会自动补这一列；
 * - 线上是带卷的 PostgreSQL，库不会重建 → 缺列就是「每次成功的密钥包上传都撞
 *   `column not found`」。
 *
 * 这个用例模拟的就是那个线上库：表存在但缺列，且 v1..v6 已应用。
 */
class AuthSessionIdentityMismatchCountMigrationTest {

    @Test
    fun `an existing database at v6 gets identity_mismatch_count from v7`() {
        connectDatabase()
        transaction {
            // 既有生产库形态：auth_sessions 存在，但没有 W26 新增的那一列。
            TransactionManager.current().exec(
                """
                CREATE TABLE auth_sessions (
                    id VARCHAR(80) PRIMARY KEY,
                    user_id VARCHAR(50) NOT NULL,
                    signal_device_id INT NULL,
                    created_at BIGINT NOT NULL,
                    updated_at BIGINT NOT NULL,
                    revoked_at BIGINT NULL
                )
                """.trimIndent()
            )
            TransactionManager.current().exec(
                """
                INSERT INTO auth_sessions (id, user_id, created_at, updated_at)
                VALUES ('legacy-session', 'legacy-user', 1, 1)
                """.trimIndent()
            )
            // v1..v6 已应用：迁移链对既有库不会再跑 v1，所以新列只能由 v7 补。
            TransactionManager.current().exec(
                """
                CREATE TABLE schema_migrations (
                    version INTEGER PRIMARY KEY,
                    description VARCHAR(255) NOT NULL,
                    installed_at BIGINT NOT NULL
                )
                """.trimIndent()
            )
            for (version in 1..6) {
                TransactionManager.current().exec(
                    "INSERT INTO schema_migrations (version, description, installed_at) " +
                        "VALUES ($version, 'legacy', 0)"
                )
            }
        }

        assertEquals(listOf(7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30), runDatabaseMigrations(), "既有库应补跑新增的 v7/v8/v9/v10/v11/v12/v13/v14/v15/v16/v17/v18/v19/v20/v21/v22/v23/v24/v25/v26/v27/v28/v29/v30")
        assertEquals(emptyList(), runDatabaseMigrations(), "迁移必须幂等")

        transaction {
            val row = AuthSessions.selectAll().where { AuthSessions.id eq "legacy-session" }.first()
            assertEquals(
                0,
                row[AuthSessions.identityMismatchCount],
                "既有行补出来的计数必须是 0（不是 NULL）",
            )
            assertTrue(columnExists("auth_sessions", "identity_mismatch_count"))
        }
    }

    @Test
    fun `a fresh database still ends up with the column and the latest version`() {
        connectDatabase()
        assertEquals((1..30).toList(), runDatabaseMigrations())
        assertEquals(30, expectedMigrationVersion())
        assertEquals(30, appliedMigrationVersion())
    }

    private fun connectDatabase() {
        Database.connect(
            "jdbc:h2:mem:auth_session_mismatch_migration_${counter.incrementAndGet()};DB_CLOSE_DELAY=-1",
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

    companion object {
        private val counter = AtomicInteger()
    }
}
