package com.maodouchat.server.repository

import com.maodouchat.server.db.AuthSessions
import com.maodouchat.server.db.RevokedAccessTokens
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.DatabaseConfig
import org.jetbrains.exposed.sql.SqlLogger
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.statements.StatementContext
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * `isAccessTokenAllowed` 是每个已认证请求的必经路径（限流之后、路由之前）。
 *
 * 此前它固定发 1-3 条 SQL：users 行、可选 auth_sessions、可选 revoked_access_tokens。
 * 三次往返在 H2（进程内）只多花微秒级，但在 Postgres（真实生产）是三次网络往返 + 三次
 * 解析/绑定。这里把「允许一次请求只发一条 SQL」变成可失败断言：单查询版本若退化为
 * 逐条查询，语句计数立刻红。
 */
class AccessTokenCheckQueryCountTest {

    private class CountingLogger : SqlLogger {
        val statements = AtomicInteger()
        override fun log(context: StatementContext, transaction: Transaction) {
            statements.incrementAndGet()
        }
    }

    private fun setupDb(): CountingLogger {
        val logger = CountingLogger()
        val url =
            "jdbc:h2:mem:access-check-count-${kotlin.random.Random.nextInt(1_000_000)};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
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
                it[id] = "u1"
                it[name] = "u1"
                it[email] = "u1@test.local"
                it[passwordHash] = "x"
                it[Users.accessTokenVersion] = 3L
            }
            AuthSessions.insert {
                it[id] = "s1"
                it[userId] = "u1"
                it[createdAt] = 1L
                it[updatedAt] = 1L
            }
        }
        return logger
    }

    @Test
    fun `allowed token costs a single statement`() {
        val logger = setupDb()
        val repo = AuthTokenRepository()
        logger.statements.set(0)
        val allowed = runBlocking { repo.isAccessTokenAllowed("u1", 3L, "tok-1", "s1") }
        assertTrue(allowed)
        assertTrue(
            logger.statements.get() == 1,
            "isAccessTokenAllowed 应只发 1 条 SQL，实际 ${logger.statements.get()}",
        )
    }

    @Test
    fun `denials keep the same semantics`() {
        val logger = setupDb()
        val repo = AuthTokenRepository()

        logger.statements.set(0)
        assertFalse(
            runBlocking { repo.isAccessTokenAllowed("u1", 2L, "tok-1", "s1") },
            "tokenVersion 不一致必须拒绝",
        )
        assertTrue(logger.statements.get() == 1)

        transaction {
            AuthSessions.update({ AuthSessions.id eq "s1" }) { it[revokedAt] = 2L }
        }
        assertFalse(
            runBlocking { repo.isAccessTokenAllowed("u1", 3L, "tok-1", "s1") },
            "已吊销会话必须拒绝",
        )

        transaction {
            RevokedAccessTokens.insert {
                it[tokenId] = "tok-1"
                it[userId] = "u1"
                it[expiresAt] = Long.MAX_VALUE
                it[revokedAt] = 3L
            }
        }
        assertFalse(
            runBlocking { repo.isAccessTokenAllowed("u1", 3L, "tok-1", "s1") },
            "已吊销 access token 必须拒绝",
        )

        assertTrue(
            runBlocking { repo.isAccessTokenAllowed("u1", 3L, "tok-2", null) },
            "未吊销的 token 且无会话要求时必须放行",
        )
        assertFalse(
            runBlocking { repo.isAccessTokenAllowed("u1", 3L, "tok-2", null, requireAuthSession = true) },
            "requireAuthSession 且缺 authSessionId 必须拒绝",
        )

        transaction {
            Users.update({ Users.id eq "u1" }) {
                it[suspendedUntil] = System.currentTimeMillis() + 60_000
            }
        }
        assertFalse(
            runBlocking { repo.isAccessTokenAllowed("u1", 3L, "tok-2", null) },
            "封禁期内必须拒绝",
        )

        transaction {
            Users.update({ Users.id eq "u1" }) {
                it[suspendedUntil] = 0L
                it[deletedAt] = System.currentTimeMillis()
            }
        }
        assertFalse(
            runBlocking { repo.isAccessTokenAllowed("u1", 3L, "tok-2", null) },
            "已删除用户必须拒绝",
        )
    }
}
