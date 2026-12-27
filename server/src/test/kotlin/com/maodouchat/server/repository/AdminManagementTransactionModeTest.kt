package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫管理后台仓储簇的事务模式：6 个 `AdminManagement*.kt` 文件共 17 个入口
 * 必须全部是 `suspend` + `serverTransaction {`，不得退回阻塞的同步事务；
 * 同时守卫路由支撑层 `recordAdminAudit` 与 `AdminCsvExportTable.recordAudit` 保持 `suspend`。
 *
 * 直接扫源码原文而不剥注释：避免再多一份 `stripComments` 拷贝（项目门禁冻结该助手拷贝清单）。
 */
class AdminManagementTransactionModeTest {

    @Test
    fun `every admin management repository entry uses a suspended IO transaction`() {
        val targets = listOf(
            "AdminManagementAudit.kt" to listOf("recordAuditBatch", "recordAudit", "searchMessageMetadata"),
            "AdminManagementPosts.kt" to listOf("listAdminPosts", "listAdminComments"),
            "AdminManagementRisk.kt" to listOf("listRiskEvents", "resolveRiskEvent"),
            "AdminManagementSession.kt" to listOf("signalDevices", "pushTokens", "listAdminChats", "dissolveGroupChat"),
            "AdminManagementSystem.kt" to listOf("systemOverviewStats", "opsSnapshot"),
            "AdminManagementUsers.kt" to listOf("listUsers", "getUserAdmin", "getUserDetail", "listPushTokens"),
        )

        var totalSuspended = 0
        targets.forEach { (fileName, functions) ->
            val source = locate("src/main/kotlin/com/maodouchat/server/repository/$fileName").readText()
            val missingSuspend = functions.filterNot { name ->
                Regex("""suspend fun AdminManagementRepository\.$name\(""").containsMatchIn(source)
            }
            assertEquals(emptyList(), missingSuspend, "$fileName 这些入口必须是 suspend fun：$missingSuspend")
            assertEquals(
                0,
                BLOCKING_TRANSACTION.findAll(source).count(),
                "$fileName 不得再有阻塞的同步事务",
            )
            val suspendedCount = SUSPENDED_IO_TRANSACTION.findAll(source).count()
            assertEquals(
                functions.size,
                suspendedCount,
                "$fileName 的 ${functions.size} 个入口应各自使用 serverTransaction {",
            )
            totalSuspended += suspendedCount
        }
        assertEquals(17, totalSuspended, "AdminManagement 簇应共含 17 个 serverTransaction { 入口")
    }

    @Test
    fun `admin audit helper and export table callback remain suspend`() {
        val support = locate("src/main/kotlin/com/maodouchat/server/plugins/admin/support/AdminSupport.kt").readText()
        assertTrue(
            support.contains("internal suspend fun recordAdminAudit("),
            "AdminSupport.recordAdminAudit 必须保持 suspend。",
        )

        val exportTable = locate("src/main/kotlin/com/maodouchat/server/plugins/admin/table/AdminCsvExportTable.kt").readText()
        assertTrue(
            exportTable.contains("recordAudit: suspend ("),
            "AdminCsvExportTable 的 recordAudit 回调必须保持 suspend 函数类型。",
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
