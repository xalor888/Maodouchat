package com.maodouchat.server.db

import org.jetbrains.exposed.sql.Column
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.QueryBuilder
import org.jetbrains.exposed.sql.Table
import org.jetbrains.exposed.sql.transactions.transaction
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// SQL 日桶表达式的 oracle：CAST(<列> / 86400000 AS BIGINT)。
// 列名渲染走 Exposed 自身（方言相关，H2 下大写），wrapper 文本才是被测逻辑。
// 生产侧见 SqlExpressions.kt；渲染须在事务内，故先连 H2 内存库。
private fun renderColumn244(col: Column<Long>, prepared: Boolean = false): String {
    val qb = QueryBuilder(prepared)
    col.toQueryBuilder(qb)
    return qb.toString()
}

private fun dayBucketOracle244(col: Column<Long>): String =
    "CAST(" + renderColumn244(col) + " / 86400000 AS BIGINT)"

private fun dayBucketRender244(col: Column<Long>, prepared: Boolean = false): String {
    val qb = QueryBuilder(prepared)
    dayBucketExpression(col).toQueryBuilder(qb)
    return qb.toString()
}

class SqlDayBucketFuzzTest {

    // 本地反射 runner 不跑 @BeforeTest，CI 的 JUnit 会跑；每例开头都显式连一次最稳妥
    private fun ensureConnected244() {
        Database.connect("jdbc:h2:mem:daybucket244;DB_CLOSE_DELAY=-1", driver = "org.h2.Driver")
    }

    @Test
    fun `randomDayBucketMatchesOracle`() {
        ensureConnected244()
        val random = Random(24420)
        transaction {
            repeat(100) {
                val tableName = buildString {
                    append(('a'..'z').random(random))
                    repeat(random.nextInt(0, 12)) {
                        append(listOf('a', 'b', 'c', 'x', 'y', 'z', '0', '1', '_')[random.nextInt(9)])
                    }
                }
                val colName = buildString {
                    append(('a'..'z').random(random))
                    repeat(random.nextInt(0, 10)) {
                        append(listOf('a', 'b', 'c', 'x', 'y', 'z', '0', '1', '_')[random.nextInt(9)])
                    }
                }
                val table = object : Table(tableName) {
                    val ts = long(colName)
                }
                val rendered = dayBucketRender244(table.ts)
                assertEquals(dayBucketOracle244(table.ts), rendered)
                assertTrue(rendered.startsWith("CAST("))
                assertTrue(rendered.endsWith(" / 86400000 AS BIGINT)"))
                assertTrue(rendered.contains(colName, ignoreCase = true))
                assertTrue(rendered.contains(tableName, ignoreCase = true))
            }
        }
    }

    @Test
    fun `preparedAndUnpreparedRenderSame`() {
        ensureConnected244()
        transaction {
            val table = object : Table("events") {
                val ts = long("created_at_ms")
            }
            assertEquals(dayBucketRender244(table.ts, false), dayBucketRender244(table.ts, true))
        }
    }

    @Test
    fun `pinnedRendering`() {
        ensureConnected244()
        transaction {
            val table = object : Table("events") {
                val ts = long("created_at_ms")
            }
            // H2 方言把未加引号的标识符大写
            assertEquals("CAST(EVENTS.CREATED_AT_MS / 86400000 AS BIGINT)", dayBucketRender244(table.ts))
            val stats = object : Table("rate_limit_stats") {
                val bucket = long("bucket_start_ms")
            }
            assertEquals("CAST(RATE_LIMIT_STATS.BUCKET_START_MS / 86400000 AS BIGINT)", dayBucketRender244(stats.bucket))
        }
    }

    @Test
    fun `mixedCaseNamesRenderUppercased`() {
        ensureConnected244()
        transaction {
            val table = object : Table("Events") {
                val ts = long("CreatedAtMs")
            }
            val rendered = dayBucketRender244(table.ts)
            assertEquals(dayBucketOracle244(table.ts), rendered)
            assertTrue(rendered.startsWith("CAST("))
            assertTrue(rendered.endsWith(" / 86400000 AS BIGINT)"))
        }
    }
}
