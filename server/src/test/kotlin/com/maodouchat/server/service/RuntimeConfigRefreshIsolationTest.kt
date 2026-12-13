package com.maodouchat.server.service

import com.maodouchat.server.db.initDatabase
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 池满时 `RuntimeConfigService.get()` 不得在调用线程里做同步 DB 刷新。
 *
 * 复现方式：连接池限制为 1，另一个事务占住唯一连接；4 个以
 * `eventLoopGroupProxy-*` 命名的线程同时读配置。旧实现会在
 * `refreshIfStale` 的监视器上串行排队并等待 Hikari 连接；新实现只安排后台单飞
 * 刷新，调用线程立即返回旧快照。
 */
class RuntimeConfigRefreshIsolationTest {

    @Test
    fun `stale refresh returns immediately when the pool is exhausted`() = runBlocking {
        val dataSource = HikariDataSource(
            HikariConfig().apply {
                jdbcUrl = "jdbc:h2:mem:runtime-config-pool-${UUID.randomUUID()};DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000"
                driverClassName = "org.h2.Driver"
                maximumPoolSize = 1
                minimumIdle = 1
                connectionTimeout = 1_500
                poolName = "runtime-config-pool-test"
            }
        )
        val release = CountDownLatch(1)
        try {
            Database.connect(dataSource)
            initDatabase()
            RuntimeConfigService.invalidate()

            val holderReady = CountDownLatch(1)
            val holder = thread(name = "pool-holder") {
                transaction(TransactionManager.defaultDatabase) {
                    exec("SELECT 1")
                    holderReady.countDown()
                    release.await(5, TimeUnit.SECONDS)
                }
            }
            assertTrue(holderReady.await(2, TimeUnit.SECONDS), "占池事务未启动")
            val deadline = System.currentTimeMillis() + 2_000
            while (dataSource.hikariPoolMXBean.activeConnections < 1 && System.currentTimeMillis() < deadline) {
                Thread.sleep(10)
            }
            assertEquals(1, dataSource.hikariPoolMXBean.activeConnections, "测试前置：唯一连接必须被占住")

            val start = CountDownLatch(1)
            val readers = (1..4).map { index ->
                thread(name = "eventLoopGroupProxy-4-$index") {
                    start.await()
                    RuntimeConfigService.get(RuntimeConfigService.KEY_ALLOW_REGISTRATION)
                }
            }
            val startedAt = System.nanoTime()
            start.countDown()
            readers.forEach { it.join(1_000) }
            val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000

            readers.forEach { assertFalse(it.isAlive, "get() 不得阻塞等待连接池：${it.name}") }
            assertTrue(elapsedMs < 500, "池满时 get() 耗时 ${elapsedMs}ms，同步刷新又回来了")

            val blocked = Thread.getAllStackTraces().filterKeys { thread ->
                thread.name.startsWith("eventLoopGroupProxy-") &&
                    thread.state == Thread.State.BLOCKED
            }
            assertTrue(blocked.isEmpty(), "事件循环线程不得在配置刷新监视器上排队：${blocked.keys.map { it.name }}")
        } finally {
            release.countDown()
            dataSource.close()
        }
    }
}
