package com.maodouchat.server.repository

import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.DatabaseConfig
import org.jetbrains.exposed.sql.SqlLogger
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.statements.StatementContext
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 在线状态广播的可见性过滤必须批量查，不能随在线人数线性发 SQL。 */
class PresenceVisibilityQueryCountTest {

    private class CountingLogger : SqlLogger {
        val statements = AtomicInteger()
        override fun log(context: StatementContext, transaction: Transaction) {
            statements.incrementAndGet()
        }
    }

    @Test
    fun `visibility lookup for 5000 viewers stays a constant number of queries`() = runBlocking {
        val logger = CountingLogger()
        val url =
            "jdbc:h2:mem:presence-count-${kotlin.random.Random.nextInt(1_000_000)};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        Database.connect(
            url,
            driver = "org.h2.Driver",
            user = "sa",
            password = "",
            databaseConfig = DatabaseConfig { sqlLogger = logger },
        )
        initDatabase()
        transaction {
            Users.insert {
                it[id] = "target"
                it[name] = "target"
                it[email] = "target@test.local"
                it[passwordHash] = "x"
            }
            Users.update({ Users.id eq "target" }) {
                it[showOnline] = true
                it[onlineVisibility] = "contacts"
            }
        }
        val viewers = List(5_000) { "viewer-$it" }
        logger.statements.set(0)

        val visible = UserRepository().onlineVisibleViewerIds("target", viewers)

        assertTrue(visible.isEmpty())
        assertEquals(
            3,
            logger.statements.get(),
            "5000 viewer 只能发 users + presence_exceptions + friendships 三条 SQL，实际 ${logger.statements.get()}",
        )
    }
}
