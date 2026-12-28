package com.maodouchat.server.db.migration

import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 既有生产库的 signaling_watermarks 主键是 (from_user_id, call_id)。
 * v10 必须为它补出 to_user_id 并把主键扩成三列，否则升级后两个群成员仍共享水位；
 * 同时旧水位行要保留（to_user_id 空串，不再匹配真实收件人），迁移要幂等。
 */
class SignalingWatermarkPerTargetMigrationTest {

    @Test
    fun `an existing v9 database gets recipient scoped watermark primary key from v10`() {
        connectDatabase()
        transaction {
            TransactionManager.current().exec(
                """
                CREATE TABLE signaling_watermarks (
                    from_user_id VARCHAR(50) NOT NULL,
                    call_id VARCHAR(100) NOT NULL,
                    max_epoch BIGINT NOT NULL DEFAULT 0,
                    max_sequence BIGINT NOT NULL DEFAULT 0,
                    updated_at BIGINT NOT NULL,
                    CONSTRAINT pk_signaling_watermarks PRIMARY KEY (from_user_id, call_id)
                )
                """.trimIndent()
            )
            TransactionManager.current().exec(
                "INSERT INTO signaling_watermarks (from_user_id, call_id, max_epoch, max_sequence, updated_at) " +
                    "VALUES ('u1', 'call-legacy', 4, 9, 1)"
            )
            TransactionManager.current().exec(
                """
                CREATE TABLE schema_migrations (
                    version INTEGER PRIMARY KEY,
                    description VARCHAR(255) NOT NULL,
                    installed_at BIGINT NOT NULL
                )
                """.trimIndent()
            )
            for (version in 1..9) {
                TransactionManager.current().exec(
                    "INSERT INTO schema_migrations (version, description, installed_at) VALUES ($version, 'legacy', 0)"
                )
            }
        }

        assertEquals(listOf(10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30), runDatabaseMigrations(), "既有 v9 库只应补跑 v10/v11/v12/v13/v14/v15/v16/v17/v18/v19/v20/v21/v22/v23/v24/v25/v26/v27/v28/v29/v30")
        assertEquals(emptyList(), runDatabaseMigrations(), "v10/v11/v12/v13/v14/v15/v16/v17/v18/v19/v20/v21 必须幂等")
        transaction { assertTrue(columnExists("signaling_watermarks", "to_user_id")) }

        transaction {
            val legacy = TransactionManager.current().exec(
                "SELECT to_user_id, max_sequence FROM signaling_watermarks WHERE from_user_id = 'u1' AND call_id = 'call-legacy'"
            ) { rs ->
                rs.next()
                rs.getString(1) to rs.getLong(2)
            }
            assertEquals("", legacy?.first, "旧水位行保留且收件人为空串，不再命中真实收件人")
            assertEquals(9L, legacy?.second)
        }

        // 同一 (发送方, callId) 现在允许为不同收件人各存一行（旧两列主键会在这条 INSERT 撞主键）。
        transaction {
            TransactionManager.current().exec(
                "INSERT INTO signaling_watermarks (from_user_id, call_id, to_user_id, max_epoch, max_sequence, updated_at) " +
                    "VALUES ('u1', 'call_live', 'u2', 5, 1, 2)"
            )
        }
        transaction {
            TransactionManager.current().exec(
                "INSERT INTO signaling_watermarks (from_user_id, call_id, to_user_id, max_epoch, max_sequence, updated_at) " +
                    "VALUES ('u1', 'call_live', 'u3', 5, 2, 3)"
            )
        }
        transaction {
            val rows = TransactionManager.current().exec(
                "SELECT COUNT(*) FROM signaling_watermarks WHERE from_user_id = 'u1' AND call_id = 'call_live'"
            ) { rs ->
                rs.next()
                rs.getInt(1)
            }
            assertEquals(2, rows, "群呼两个成员各自一行水位")
        }
    }

    private fun connectDatabase() {
        Database.connect(
            "jdbc:h2:mem:signaling_watermark_target_migration_${counter.incrementAndGet()};DB_CLOSE_DELAY=-1",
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
