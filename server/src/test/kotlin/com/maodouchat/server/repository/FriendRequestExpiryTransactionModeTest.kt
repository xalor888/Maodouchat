package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫好友请求过期清理的事务模式：`FriendRepository.expireStalePending` 必须是
 * `suspend` + `newSuspendedTransaction(Dispatchers.IO)`，不得退回阻塞的同步事务。
 *
 * 该入口由 `MaintenanceRunner` 的周期清理循环调用，阻塞式事务会占住执行它的线程。
 *
 * 直接扫源码原文而不剥注释：被扫文件注释里不含阻塞事务字样，也避免再多一份
 * `stripComments` 拷贝（项目有一条门禁冻结该助手函数的拷贝清单）。
 */
class FriendRequestExpiryTransactionModeTest {

    @Test
    fun `friend request expiry uses a suspended IO transaction`() {
        val code = locate("src/main/kotlin/com/maodouchat/server/repository/FriendRequestExpiry.kt").readText()

        assertTrue(
            code.contains("suspend fun FriendRepository.expireStalePending("),
            "expireStalePending 必须是 suspend 函数。",
        )
        assertTrue(
            code.contains("newSuspendedTransaction(Dispatchers.IO)"),
            "expireStalePending 必须用 newSuspendedTransaction(Dispatchers.IO)。",
        )
        assertEquals(0, BLOCKING_TRANSACTION.findAll(code).count(), "FriendRequestExpiry 不得再有阻塞事务")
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
