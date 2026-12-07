package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫风控规则 CRUD 的事务模式：`ModerationRuleCrud.kt` 里的 5 个入口必须是
 * `suspend` + `newSuspendedTransaction(Dispatchers.IO)`，不得退回阻塞的同步事务。
 *
 * 这 5 个入口被 `/api/admin/moderation-rules*` 管理端路由直接调用，阻塞式事务会把
 * 管理端请求的 SQL 压在 Netty 事件循环线程上。
 *
 * 直接扫源码原文而不剥注释：被扫文件已保证注释里不出现阻塞事务的字样，
 * 也避免再多一份 `stripComments` 拷贝（项目有一条门禁冻结该助手函数的拷贝清单）。
 */
class ModerationRuleTransactionModeTest {

    @Test
    fun `moderation rule CRUD uses suspended IO transactions`() {
        val code = locate("src/main/kotlin/com/maodouchat/server/repository/ModerationRuleCrud.kt").readText()

        val entries = listOf("getRules", "ruleExists", "updateRule", "createRule", "deleteRule")
        val offenders = entries.filterNot { name ->
            Regex("suspend fun ModerationRuleRepository\\.$name\\(").containsMatchIn(code)
        }
        assertEquals(emptyList(), offenders, "这些入口必须改成 suspend fun：$offenders")

        assertEquals(
            0,
            BLOCKING_TRANSACTION.findAll(code).count(),
            "ModerationRuleCrud 不得再有阻塞的同步事务",
        )
        assertTrue(
            Regex("newSuspendedTransaction\\(Dispatchers\\.IO\\)").findAll(code).count() >= 5,
            "5 个入口都应使用 newSuspendedTransaction(Dispatchers.IO)",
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
    }
}
