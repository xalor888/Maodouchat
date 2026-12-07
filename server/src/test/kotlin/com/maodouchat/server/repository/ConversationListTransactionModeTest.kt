package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫 `/api/chats` 热路径的事务模式：`ConversationQueryRepository.listForUser` 必须走
 * [org.jetbrains.exposed.sql.transactions.experimental.newSuspendedTransaction]（切到
 * `Dispatchers.IO`），不得退回阻塞的同步事务。
 *
 * 为什么这条要有守卫：阻塞式事务会把 SQL 跑在 Ktor handler 所在的 Netty 事件循环线程上，
 * 一段慢查询就能卡住该循环上的所有连接。棘轮测试只能数「还剩几处」，数不出
 * 「哪一处改对了又退回去」——所以这条单独钉住热路径。
 *
 * 这里直接扫源码原文而不剥注释：被扫文件已保证注释里不出现阻塞事务的字样，
 * 也避免再多一份 `stripComments` 拷贝（项目有一条门禁冻结该助手函数的拷贝清单）。
 */
class ConversationListTransactionModeTest {

    @Test
    fun `listForUser uses a suspended IO transaction instead of a blocking one`() {
        val code = locate("src/main/kotlin/com/maodouchat/server/repository/ConversationQueryList.kt").readText()

        assertTrue(
            code.contains("suspend fun ConversationQueryRepository.listForUser"),
            "listForUser 必须是 suspend 函数；否则无法把事务切到 IO 调度器。",
        )
        assertTrue(
            code.contains("newSuspendedTransaction(Dispatchers.IO)"),
            "listForUser 必须用 newSuspendedTransaction(Dispatchers.IO) 承载事务。",
        )
        assertTrue(
            !BLOCKING_TRANSACTION.containsMatchIn(code),
            "listForUser 不得退回阻塞的同步事务——那会卡住 Netty 事件循环。",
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
