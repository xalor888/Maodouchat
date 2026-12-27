package com.maodouchat.server.service

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * 守卫运营统计只读边界的事务模式：`OperationsQueryService` 的 9 个查询入口必须全部是
 * `suspend` + `serverTransaction {`，不得退回阻塞的同步事务。
 */
class OperationsQueryTransactionModeTest {

    @Test
    fun `every operations query entry uses a suspended IO transaction`() {
        val files = listOf(
            "service/OperationsAuditQueries.kt",
            "service/OperationsDashboardQueries.kt",
            "service/OperationsTrendQueries.kt",
            "service/OperationsRankingQueries.kt",
        )
        val entries = listOf(
            "auditLogs",
            "auditLogsExport",
            "dashboard",
            "systemStats",
            "trends",
            "richTrends",
            "ranking",
            "storage",
            "onlineUsers",
        )
        val code = files.joinToString("\n") { locate("src/main/kotlin/com/maodouchat/server/$it").readText() }

        val offenders = entries.filterNot { name ->
            Regex("suspend fun OperationsQueryService\\.$name\\(").containsMatchIn(code)
        }
        assertEquals(emptyList(), offenders, "这些入口必须改成 suspend fun：$offenders")

        assertEquals(
            0,
            BLOCKING_TRANSACTION.findAll(code).count(),
            "OperationsQueryService 不得再有阻塞的同步事务",
        )
        assertEquals(
            entries.size,
            SUSPENDED_IO_TRANSACTION.findAll(code).count(),
            "9 个查询入口应各自使用 serverTransaction {",
        )
    }

    private fun locate(relative: String): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            File(dir, relative).takeIf { it.isFile }?.let { return it }
            File(dir, "server/$relative").takeIf { it.isFile }?.let { return it }
            dir = dir.parentFile
        }
        fail("找不到源码文件 $relative（从 user.dir=${System.getProperty("user.dir")} 向上查找均失败）")
    }

    private companion object {
        val BLOCKING_TRANSACTION = Regex("""\btransaction[ \t]*[({]""")
        val SUSPENDED_IO_TRANSACTION = Regex("""\bserverTransaction\s*\{""")
    }
}
