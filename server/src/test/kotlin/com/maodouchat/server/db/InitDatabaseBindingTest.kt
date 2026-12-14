package com.maodouchat.server.db

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.experimental.newSuspendedTransaction
import org.jetbrains.exposed.sql.transactions.transaction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 回归：`initDatabase()` 必须把表建到**最近一次 connect 的库**上。
 *
 * Exposed 0.46 会把每个线程的 `TransactionManager` 钉在它第一次开事务时的库上，
 * `newSuspendedTransaction` 结束后也不会清掉。同一 JVM 内多测试方法各 connect 一个新库时，
 * 无参事务仍可能落到上一个方法的库——于是新库一张表都没有，后续业务 SQL 报
 * `Table ... not found (this database is empty)`。
 *
 * 因此 `initDatabase()` 显式 `transaction(TransactionManager.defaultDatabase) { }`；
 * 回退证明：改回无参事务时本测试红（新库表数 0）。
 */
class InitDatabaseBindingTest {

    @Test
    fun `initDatabase targets the most recently connected database`() {
        connectAndInit()
        // 复现「线程已被钉在旧库上」：在 suspend 事务里真的跑一条 SQL（会取连接）。
        runBlocking {
            newSuspendedTransaction(Dispatchers.IO) {
                exec("SELECT 1") { rs -> rs.next() }
            }
        }

        val nextUrl = "jdbc:h2:mem:init-binding-next-${System.nanoTime()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        val next = Database.connect(nextUrl, driver = "org.h2.Driver")
        initDatabase()

        val tableCount = transaction(next) {
            exec("SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = 'PUBLIC'") { rs ->
                rs.next()
                rs.getInt(1)
            } ?: 0
        }
        assertTrue(tableCount > 0, "initDatabase() 必须把表建在最近 connect 的库上，实际表数=$tableCount")

        // 同样关键：建表后的种子写入（createDefaultUsers / seedGroup 这类）也必须在**新库**里，
        // 否则登录查不到用户 → 路由断言红（CI 上表现为 NewFeaturesRouteTest/ServerAuthzMatrix
        // 这类多方法类的随机 AssertionFailedError）。
        transaction {
            Users.insert {
                it[Users.id] = "u-bind"; it[Users.name] = "u-bind"
                it[Users.email] = "u-bind@x"; it[Users.passwordHash] = "x"
            }
        }
        val usersInNext = transaction(next) { Users.selectAll().count() }
        assertEquals(1L, usersInNext, "initDatabase() 之后的无参写入必须落在最近 connect 的库上")
    }

    private fun connectAndInit() {
        val url = "jdbc:h2:mem:init-binding-first-${System.nanoTime()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        Database.connect(url, driver = "org.h2.Driver")
        initDatabase()
    }
}
