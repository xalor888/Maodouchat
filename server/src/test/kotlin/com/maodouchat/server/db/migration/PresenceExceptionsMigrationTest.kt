package com.maodouchat.server.db.migration

import com.maodouchat.server.db.PresenceExceptions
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
import kotlin.test.assertTrue

/** v13：既有库补 presence_exceptions 表与 owner 索引；新库直接由表定义建表，且 H2/PG SQL 兼容。 */
class PresenceExceptionsMigrationTest {

    @Test
    fun `an existing v12 database gains presence_exceptions table and index from v13`() {
        connectDatabase(postgresMode = false)
        val upToV12 = DatabaseMigrations.all.takeWhile { it.version <= 12 }
        assertEquals((1..12).toList(), MigrationRunner(upToV12).run())
        transaction {
            TransactionManager.current().exec("DROP TABLE IF EXISTS presence_exceptions")
        }
        assertEquals(listOf(13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30), runDatabaseMigrations(), "既有 v12 库应补跑 v13/v14/v15/v16/v17/v18/v19/v20/v21/v22/v23/v24/v25/v26/v27/v28/v29/v30")
        assertEquals(emptyList(), runDatabaseMigrations(), "v13/v14/v15/v16/v17/v18/v19/v20/v21 迁移必须幂等")
        verifyTableAndConstraints()
    }

    @Test
    fun `v13 migration SQL is idempotent in PostgreSQL compatibility mode`() {
        connectDatabase(postgresMode = true)
        val upToV12 = DatabaseMigrations.all.takeWhile { it.version <= 12 }
        assertEquals((1..12).toList(), MigrationRunner(upToV12).run())
        transaction {
            TransactionManager.current().exec("DROP TABLE IF EXISTS presence_exceptions")
        }
        assertEquals(listOf(13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30), runDatabaseMigrations())
        // 直接重跑 v13 apply() 验证 CREATE TABLE/INDEX IF NOT EXISTS 幂等。
        transaction {
            DatabaseMigrations.all.first { it.version == 13 }.apply()
        }
        verifyTableAndConstraints()
    }

    @Test
    fun `a fresh database reaches v13 with presence_exceptions present`() {
        connectDatabase(postgresMode = false)
        assertEquals((1..30).toList(), runDatabaseMigrations())
        assertEquals(30, expectedMigrationVersion())
        assertEquals(30, appliedMigrationVersion())
        transaction { assertTrue(tableExists("presence_exceptions")) }
    }

    private fun verifyTableAndConstraints() {
        transaction {
            assertTrue(tableExists("presence_exceptions"))
            assertTrue(indexExists("presence_exceptions", "idx_presence_exceptions_owner"))
            PresenceExceptions.insert {
                it[ownerId] = "u1"
                it[targetId] = "u2"
                it[kind] = "DENY"
                it[updatedAt] = 1L
            }
            assertEquals(1, PresenceExceptions.selectAll().count())
        }
        // 复合主键 (owner_id, target_id) 拦截重复插入
        assertFailsWith<ExposedSQLException> {
            transaction {
                PresenceExceptions.insert {
                    it[ownerId] = "u1"
                    it[targetId] = "u2"
                    it[kind] = "ALLOW"
                    it[updatedAt] = 2L
                }
            }
        }
    }

    private fun connectDatabase(postgresMode: Boolean) {
        val mode = if (postgresMode) ";MODE=PostgreSQL" else ""
        Database.connect(
            "jdbc:h2:mem:presence_exceptions_migration_${counter.incrementAndGet()}$mode;DB_CLOSE_DELAY=-1",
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
