package com.maodouchat.server.service

import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureRouting
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.UserRepository
import io.ktor.server.application.Application
import io.ktor.server.testing.testApplication
import org.jetbrains.exposed.sql.Database
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 回归：同一 JVM 内「上一个测试方法的 app 已停止」「下一个测试方法刚 connect 了新库」时，
 * 上一个 app 遗留的后台维护协程不得把 SQL 打到新库上。
 *
 * 复现的正是 CI `Server` 作业 1632/1633 的那条随机红：`ApplicationStopped` 里旧的
 * `scope.cancel()` 只是**请求**取消，而 [MaintenanceRunner] 的两个循环在 `delay()` 之前
 * 没有任何挂起点，cancel 返回后它还会继续跑完本轮清理；同时 Exposed 的 `transaction {}`
 * 解析的是进程级「最近一次 connect 的库」（`TransactionManager.databases` 队首）。
 * 于是下一个测试方法刚 connect、还没 `initDatabase()` 时，遗留协程的 `JOB_LEASES`
 * 查询就报 `Table ... not found`——恰好落在 `createDefaultUsers()` / `configureRouting()`。
 *
 * 测试环境约定关闭后台维护（与 `server/build.gradle.kts` 里
 * `MAINTENANCE_RUNNER_ENABLED=false` 一致）：修复前该开关不存在，循环照跑，本测试红。
 */
class MaintenanceDatabaseIsolationTest {

    // 显式声明测试环境的契约（等同一个测试基类里的统一设置）。
    init {
        System.setProperty(MAINTENANCE_RUNNER_FLAG, "false")
        System.setProperty("JWT_SECRET", "test-secret-12345678901234567890")
        System.setProperty("SEED_DEMO_USERS", "false")
        System.setProperty("AUTH_RATE_LIMIT_PER_MINUTE", "1000")
        System.setProperty("DATABASE_DRIVER", "org.h2.Driver")
    }

    private fun Application.moduleUnderTest() {
        val userRepo = UserRepository()
        configureAuthentication()
        configureSerialization()
        configureStatusPages()
        configureRouting(userRepo = userRepo, postRepo = PostRepository())
    }

    private fun connect(url: String) {
        System.setProperty("DATABASE_URL", url)
        Database.connect(url, driver = "org.h2.Driver")
    }

    private fun maintenanceLeak(captured: List<Throwable>): Throwable? =
        captured.firstOrNull { it.stackTraceToString().contains("MaintenanceRunner") }

    @Test
    fun `a stopped app never runs maintenance SQL against the next test's database`() {
        val captured = CopyOnWriteArrayList<Throwable>()
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        // 遗留协程里的异常没有 CoroutineExceptionHandler，最终会落到线程默认未捕获处理器。
        Thread.setDefaultUncaughtExceptionHandler { _, error -> captured += error }
        try {
            repeat(ITERATIONS) { index ->
                val appDb = dbUrl("app", index)
                val nextDb = dbUrl("next", index)

                // ── 本轮 = 同一个 JVM 里的两个连续测试方法 ──
                connect(appDb)
                initDatabase()
                testApplication {
                    application { moduleUnderTest() }
                    startApplication()
                }

                // 下一个方法：先 connect 新库。建表之前就是 CI 里炸的那个窗口。
                connect(nextDb)
                captured.clear()
                val deadline = System.currentTimeMillis() + LEAK_WINDOW_MS
                while (System.currentTimeMillis() < deadline && maintenanceLeak(captured) == null) {
                    Thread.sleep(20)
                }

                val leak = maintenanceLeak(captured)
                if (leak != null) {
                    assertTrue(
                        false,
                        "第 ${index + 1} 轮：上一个 app 的维护协程把 SQL 打到了新库（$nextDb）。\n" +
                            leak.stackTraceToString().lineSequence().take(25).joinToString("\n"),
                    )
                }

                // 收尾建表，避免残留噪声影响下一轮。
                initDatabase()
            }
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previousHandler)
        }
    }

    private fun dbUrl(kind: String, index: Int): String =
        "jdbc:h2:mem:maint-$kind-$index-${System.nanoTime()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"

    private companion object {
        const val MAINTENANCE_RUNNER_FLAG = "MAINTENANCE_RUNNER_ENABLED"
        const val ITERATIONS = 3
        const val LEAK_WINDOW_MS = 1_500L
    }
}
