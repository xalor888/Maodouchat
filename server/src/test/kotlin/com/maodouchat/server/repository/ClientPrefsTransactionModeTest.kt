package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫客户端偏好云同步的事务模式：`ClientPrefsRead.kt` / `ClientPrefsWrite.kt` 的
 * `get` / `update` 必须是 `suspend` + `newSuspendedTransaction(Dispatchers.IO)`，
 * 不得退回阻塞的同步事务。
 *
 * 两个入口被 `/api/client-prefs` 的 GET/PUT 直接调用，阻塞式事务会把 SQL 压在
 * Netty 事件循环线程上。
 *
 * 直接扫源码原文而不剥注释：被扫文件注释里不含阻塞事务字样，也避免再多一份
 * `stripComments` 拷贝（项目有一条门禁冻结该助手函数的拷贝清单）。
 */
class ClientPrefsTransactionModeTest {

    @Test
    fun `client prefs sync uses suspended IO transactions`() {
        val read = locate("src/main/kotlin/com/maodouchat/server/repository/ClientPrefsRead.kt").readText()
        val write = locate("src/main/kotlin/com/maodouchat/server/repository/ClientPrefsWrite.kt").readText()

        assertTrue(
            read.contains("suspend fun ClientPrefsRepository.get(userId: String): ClientPrefsDto = newSuspendedTransaction(Dispatchers.IO)"),
            "get 必须是 suspend + newSuspendedTransaction(Dispatchers.IO)。",
        )
        assertTrue(
            write.contains("suspend fun ClientPrefsRepository.update(userId: String, request: ClientPrefsUpdateRequest): ClientPrefsDto = newSuspendedTransaction(Dispatchers.IO)"),
            "update 必须是 suspend + newSuspendedTransaction(Dispatchers.IO)。",
        )
        assertEquals(0, BLOCKING_TRANSACTION.findAll(read).count(), "ClientPrefsRead 不得再有阻塞事务")
        assertEquals(0, BLOCKING_TRANSACTION.findAll(write).count(), "ClientPrefsWrite 不得再有阻塞事务")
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
