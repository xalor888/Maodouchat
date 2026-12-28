package com.maodouchat.server.db.migration

import com.maodouchat.server.db.UserEvents
import com.maodouchat.server.db.UserSyncPoints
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

/** v17：既有 v16 库补 user_sync_points 与 user_events 表、索引与主键约束；H2/PG SQL 兼容且幂等。 */
class UserSyncPointsMigrationTest {

    @Test
    fun `an existing v16 database gains user_sync_points and user_events from v17`() {
        connectDatabase(postgresMode = false)
        val upToV16 = DatabaseMigrations.all.takeWhile { it.version <= 16 }
        assertEquals((1..16).toList(), MigrationRunner(upToV16).run())
        transaction {
            TransactionManager.current().exec("DROP TABLE IF EXISTS user_sync_points")
            TransactionManager.current().exec("DROP TABLE IF EXISTS user_events")
        }
        assertEquals(listOf(17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30), runDatabaseMigrations(), "既有 v16 库应补跑 v17/v18/v19/v20/v21/v22/v23/v24/v25/v26/v27/v28/v29/v30")
        assertEquals(emptyList(), runDatabaseMigrations(), "v17/v18/v19/v20/v21 迁移必须幂等")
        verifyTablesAndConstraints()
    }

    @Test
    fun `v17 migration SQL is idempotent in PostgreSQL compatibility mode`() {
        connectDatabase(postgresMode = true)
        val upToV16 = DatabaseMigrations.all.takeWhile { it.version <= 16 }
        assertEquals((1..16).toList(), MigrationRunner(upToV16).run())
        transaction {
            TransactionManager.current().exec("DROP TABLE IF EXISTS user_sync_points")
            TransactionManager.current().exec("DROP TABLE IF EXISTS user_events")
        }
        assertEquals(listOf(17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30), runDatabaseMigrations())
        transaction {
            DatabaseMigrations.all.first { it.version == 17 }.apply()
        }
        verifyTablesAndConstraints()
    }

    @Test
    fun `a fresh database reaches v17 with user sync tables and indexes present`() {
        connectDatabase(postgresMode = false)
        assertEquals((1..30).toList(), runDatabaseMigrations())
        assertEquals(30, expectedMigrationVersion())
        assertEquals(30, appliedMigrationVersion())
        transaction {
            assertTrue(tableExists("user_sync_points"))
            assertTrue(tableExists("user_events"))
            assertTrue(indexExists("user_events", "idx_user_events_user_id_id"))
            assertTrue(indexExists("user_events", "idx_user_events_user_conversation_id"))
        }
    }

    private fun verifyTablesAndConstraints() {
        transaction {
            assertTrue(tableExists("user_sync_points"))
            assertTrue(tableExists("user_events"))
            assertTrue(indexExists("user_events", "idx_user_events_user_id_id"))
            assertTrue(indexExists("user_events", "idx_user_events_user_conversation_id"))

            UserSyncPoints.insert {
                it[userId] = "u1"
                it[deviceId] = 1
                it[pts] = 10L
                it[updatedAt] = 100L
            }
            assertEquals(1L, UserSyncPoints.selectAll().count())

            val id1 = UserEvents.insert {
                it[userId] = "u1"
                it[kind] = "MESSAGE"
                it[conversationId] = "c1"
                it[payloadRef] = "m1"
                it[createdAt] = 100L
            }[UserEvents.id]
            val id2 = UserEvents.insert {
                it[userId] = "*"
                it[kind] = "GROUP_MESSAGE"
                it[conversationId] = "g1"
                it[payloadRef] = "m2"
                it[createdAt] = 101L
            }[UserEvents.id]
            assertTrue(id2 > id1)
            assertEquals(2L, UserEvents.selectAll().count())
        }

        // user_sync_points PK (user_id, device_id)
        assertFailsWith<ExposedSQLException> {
            transaction {
                UserSyncPoints.insert {
                    it[userId] = "u1"
                    it[deviceId] = 1
                    it[pts] = 20L
                    it[updatedAt] = 200L
                }
            }
        }
    }

    private fun connectDatabase(postgresMode: Boolean) {
        val mode = if (postgresMode) ";MODE=PostgreSQL" else ""
        Database.connect(
            "jdbc:h2:mem:user_sync_points_migration_${counter.incrementAndGet()}$mode;DB_CLOSE_DELAY=-1",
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
