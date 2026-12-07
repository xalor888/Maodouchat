package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫服务消息只读簇的事务模式：`ServiceMessageReads.kt` 的 4 个入口必须是
 * `suspend` + `newSuspendedTransaction(Dispatchers.IO)`，不得退回阻塞的同步事务。
 *
 * 这些入口被 Bot 路由直接调用（转发/删除/复制/投票编辑/地理位置历史/表情），
 * 阻塞式事务会把 SQL 压在 Netty 事件循环线程上。
 *
 * 直接扫源码原文而不剥注释：被扫文件注释里不含阻塞事务字样，也避免再多一份
 * `stripComments` 拷贝（项目有一条门禁冻结该助手函数的拷贝清单）。
 */
class ServiceMessageReadsTransactionModeTest {

    @Test
    fun `service message reads use suspended IO transactions`() {
        val code = locate("src/main/kotlin/com/maodouchat/server/repository/ServiceMessageReads.kt").readText()

        val entries = listOf("getById", "list", "metadata", "reactions")
        val offenders = entries.filterNot { name ->
            Regex("suspend fun ServiceMessageRepository\\.$name\\(").containsMatchIn(code)
        }
        assertEquals(emptyList(), offenders, "这些入口必须改成 suspend fun：$offenders")

        assertEquals(
            0,
            BLOCKING_TRANSACTION.findAll(code).count(),
            "ServiceMessageReads 不得再有阻塞的同步事务",
        )
        assertTrue(
            Regex("newSuspendedTransaction\\(Dispatchers\\.IO\\)").findAll(code).count() >= 4,
            "4 个入口都应使用 newSuspendedTransaction(Dispatchers.IO)",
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
