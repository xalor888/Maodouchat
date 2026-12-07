package com.maodouchat.server.db

import java.util.Collections
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 守卫 `initDatabase()` 的并发安全：多个线程同时建表不得抛异常。
 *
 * `SchemaUtils.createMissingTablesAndColumns` 内部是「先查索引是否存在、再 `CREATE INDEX`」的
 * 非原子序列。并发调用时两个线程会同时判定某索引缺失、随后同时创建，后者抛
 * `JdbcSQLSyntaxErrorException: Index "…" already exists`——这正是 CI 里 `AuthHardeningTest`
 * 偶发红在 `initDatabase()` 的形态（本地单独跑永远绿，因为只有一条线程）。
 * `Database.kt` 用 JVM 级锁把 DDL 串行化后，该竞态消失。
 *
 * 反向证明：去掉 `createSchemaTables()` 里的锁，本用例会红（实测 8 并发 7 次
 * `Index "IDX_SIGNALING_TO_USER_TS" already exists`）。
 */
class InitDatabaseConcurrencyTest {

    @Test
    fun `initDatabase is idempotent on a clean H2 PostgreSQL database`() {
        val url = "jdbc:h2:mem:init-idempotent-${Random.nextInt(1_000_000)};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        org.jetbrains.exposed.sql.Database.connect(url, driver = "org.h2.Driver", user = "sa", password = "")

        // 第二次、第三次对已建好的库再跑一遍，必须不抛异常（CI 偶发红在 initDatabase 的直接形态）。
        repeat(3) { attempt ->
            runCatching { initDatabase() }.onFailure {
                throw AssertionError("第 ${attempt + 1} 次 initDatabase 失败：${it.message}", it)
            }
        }
    }

    @Test
    fun `concurrent initDatabase does not race on index creation`() {
        val url = "jdbc:h2:mem:init-concurrency-${Random.nextInt(1_000_000)};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        org.jetbrains.exposed.sql.Database.connect(url, driver = "org.h2.Driver", user = "sa", password = "")

        val pool = Executors.newFixedThreadPool(4)
        val errors = Collections.synchronizedList(mutableListOf<Throwable>())
        try {
            repeat(8) {
                pool.submit(Callable { runCatching { initDatabase() }.onFailure(errors::add) })
            }
            pool.shutdown()
            check(pool.awaitTermination(120, TimeUnit.SECONDS)) { "并发建表超时" }
        } finally {
            pool.shutdownNow()
        }

        assertEquals(
            emptyList(),
            errors.map { "${it::class.qualifiedName}: ${it.message?.lineSequence()?.firstOrNull()}" },
            "并发 initDatabase 不得抛异常（Exposed 建索引是先查后建的非原子序列）。",
        )
    }
}
