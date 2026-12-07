package com.maodouchat.server.db

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.experimental.newSuspendedTransaction
import org.jetbrains.exposed.sql.transactions.transaction
import java.io.File
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫挂起事务的库绑定：不得依赖「线程级默认库」。
 *
 * Exposed 0.46 会把每个线程的 `TransactionManager` 钉在它第一次开事务时的库上，
 * `Dispatchers.IO` 又是 JVM 全局池——同一 JVM 里先后连过两个库时，复用到的 IO 线程
 * 仍指向旧库，刚写入的登录会话/用户读不到，表现为 CI 上随机的
 * `401 Token 无效或已过期`（ServerAuthzMatrixRouteTest 多方法类）。
 *
 * 生产入口统一走 [serverTransaction]（显式传 db）；本测试同时钉住「缺陷本身」与「修法有效」。
 */
class ServerTransactionBindingTest {

    @Test
    fun `explicit db wins over the thread-level manager pinning`() = runBlocking {
        val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "pinned-db-thread") }
        val pinned = executor.asCoroutineDispatcher()
        try {
            connect("first")
            initDatabase()
            // 让这条线程先跑一次挂起事务（生产旧写法）：Exposed 会把当前事务绑定留在该线程上。
            withContext(pinned) { newSuspendedTransaction(pinned) { exec("SELECT 1") { rs -> rs.next() } } }

            connect("second")
            initDatabase()
            transaction {
                Users.insert {
                    it[Users.id] = "u-new"; it[Users.name] = "u-new"
                    it[Users.email] = "u-new@x"; it[Users.passwordHash] = "x"
                }
            }

            // 修法：显式 db 后不受线程状态影响（在线程已跑过旧库事务的前提下仍命中当前库）。
            val viaExplicitDb = withContext(pinned) {
                newSuspendedTransaction(pinned, db = TransactionManager.defaultDatabase) { Users.selectAll().count() }
            }
            assertEquals(1L, viaExplicitDb, "显式 db 必须命中当前库")

            // 生产统一入口 serverTransaction（内部同样显式传 db）。
            val viaServerTransaction = serverTransaction { Users.selectAll().count() }
            assertEquals(1L, viaServerTransaction, "serverTransaction 必须命中当前库")
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `main sources never open a suspended transaction without an explicit database`() {
        val root = locate("src/main/kotlin")
        val offenders = root.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".kt") }
            .filter { file ->
                file.readLines().withIndex().any { (index, line) ->
                    line.contains("newSuspendedTransaction(Dispatchers.IO") &&
                        !line.contains("db =") &&
                        !line.trimStart().startsWith("*") // KDoc 里的反例说明
                }
            }
            .map { it.relativeTo(root).path }
            .toList()
        assertEquals(
            emptyList(),
            offenders,
            "挂起事务必须显式绑定 Database（用 serverTransaction），否则会被线程级 manager 钉在旧库",
        )
    }

    private var dbIndex = 0

    private fun connect(label: String) {
        val url = "jdbc:h2:mem:binding-$label-${dbIndex++}-${System.nanoTime()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        Database.connect(url, driver = "org.h2.Driver")
    }

    private fun locate(relative: String): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            File(dir, relative).takeIf { it.isDirectory }?.let { return it }
            File(dir, "server/$relative").takeIf { it.isDirectory }?.let { return it }
            dir = dir.parentFile
        }
        fail("找不到目录 $relative（从 user.dir=${System.getProperty("user.dir")} 向上查找均失败）")
    }
}
