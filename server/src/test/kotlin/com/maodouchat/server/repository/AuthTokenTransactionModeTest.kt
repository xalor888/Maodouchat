package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫认证令牌准入 / 吊销的事务模式：`isAccessTokenAllowed`、`revoke`、
 * `revokeAndGetSession` 必须是 `suspend` + `newSuspendedTransaction(Dispatchers.IO)`，
 * 不得退回阻塞的同步事务。
 *
 * `isAccessTokenAllowed` 在**每个已认证请求**上都会被调用（Ktor JWT `validate` 块 +
 * WebSocket 握手与 watchdog 复检），是最高频的热路径；阻塞式事务会把 SQL 压在
 * Netty 事件循环线程上，直接放大到全站。
 *
 * 直接扫源码原文而不剥注释：被扫文件注释里不含阻塞事务字样，也避免再多一份
 * `stripComments` 拷贝（项目有一条门禁冻结该助手函数的拷贝清单）。
 */
class AuthTokenTransactionModeTest {

    @Test
    fun `auth token access check and revocation use suspended IO transactions`() {
        val access = locate("src/main/kotlin/com/maodouchat/server/repository/AuthTokenAccessCheck.kt").readText()
        val revoke = locate("src/main/kotlin/com/maodouchat/server/repository/AuthTokenRevocation.kt").readText()

        assertTrue(
            access.contains("suspend fun AuthTokenRepository.isAccessTokenAllowed("),
            "isAccessTokenAllowed 必须是 suspend 函数。",
        )
        assertTrue(access.contains("newSuspendedTransaction(Dispatchers.IO)"))
        assertEquals(0, BLOCKING_TRANSACTION.findAll(access).count(), "AuthTokenAccessCheck 不得再有阻塞事务")

        assertTrue(
            revoke.contains("suspend fun AuthTokenRepository.revoke("),
            "revoke 必须是 suspend 函数。",
        )
        assertTrue(
            revoke.contains("suspend fun AuthTokenRepository.revokeAndGetSession("),
            "revokeAndGetSession 必须是 suspend 函数。",
        )
        assertTrue(revoke.contains("newSuspendedTransaction(Dispatchers.IO)"))
        assertEquals(0, BLOCKING_TRANSACTION.findAll(revoke).count(), "AuthTokenRevocation 不得再有阻塞事务")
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
