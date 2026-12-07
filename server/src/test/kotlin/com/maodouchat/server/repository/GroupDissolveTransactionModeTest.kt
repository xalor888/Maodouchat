package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫群解散的事务模式：`GroupProfileRepository.dissolveGroup` 必须是 `suspend` +
 * `newSuspendedTransaction(Dispatchers.IO)`，不得退回阻塞的同步事务。
 *
 * 该入口被 `/api/chats/{id}` DELETE（群主解散）直接调用，事务体含整会话级联删除，
 * 阻塞式事务会长时间占住 Netty 事件循环线程。
 *
 * 直接扫源码原文而不剥注释：被扫文件注释里不含阻塞事务字样，也避免再多一份
 * `stripComments` 拷贝（项目有一条门禁冻结该助手函数的拷贝清单）。
 */
class GroupDissolveTransactionModeTest {

    @Test
    fun `group dissolve uses a suspended IO transaction`() {
        val code = locate("src/main/kotlin/com/maodouchat/server/repository/GroupDissolve.kt").readText()

        assertTrue(
            code.contains("suspend fun GroupProfileRepository.dissolveGroup("),
            "dissolveGroup 必须是 suspend 函数。",
        )
        assertTrue(
            code.contains("newSuspendedTransaction(Dispatchers.IO)"),
            "dissolveGroup 必须用 newSuspendedTransaction(Dispatchers.IO)。",
        )
        assertEquals(0, BLOCKING_TRANSACTION.findAll(code).count(), "GroupDissolve 不得再有阻塞事务")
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
