package com.maodouchat.server.db.migration

import com.maodouchat.server.db.Chats
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** v8：既有库补 chats.member_limit；新库直接由表定义建列。 */
class ChatMemberLimitMigrationTest {

    @Test
    fun `an existing v7 database gains member_limit from v8`() {
        connectDatabase()
        val upToV7 = DatabaseMigrations.all.takeWhile { it.version <= 7 }
        assertEquals((1..7).toList(), MigrationRunner(upToV7).run())
        transaction {
            TransactionManager.current().exec("ALTER TABLE chats DROP COLUMN member_limit")
        }
        assertEquals(listOf(8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30), runDatabaseMigrations(), "既有库应补跑 v8/v9/v10/v11/v12/v13/v14/v15/v16/v17/v18/v19/v20/v21/v22/v23/v24/v25/v26/v27/v28/v29/v30")
        assertEquals(emptyList(), runDatabaseMigrations(), "迁移必须幂等")
        transaction {
            assertTrue(columnExists("chats", "member_limit"))
            assertTrue(Chats.columns.any { it.name == "member_limit" })
        }
    }

    @Test
    fun `a fresh database reaches v9 with the column present`() {
        connectDatabase()
        assertEquals((1..30).toList(), runDatabaseMigrations())
        assertEquals(30, expectedMigrationVersion())
        assertEquals(30, appliedMigrationVersion())
        transaction { assertTrue(columnExists("chats", "member_limit")) }
    }

    private fun connectDatabase() {
        Database.connect(
            "jdbc:h2:mem:chat_member_limit_migration_${counter.incrementAndGet()};DB_CLOSE_DELAY=-1",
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
