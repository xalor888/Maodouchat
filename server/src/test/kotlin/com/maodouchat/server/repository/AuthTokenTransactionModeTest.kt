package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫整个认证令牌仓储簇的事务模式：9 个 `AuthToken*.kt` 文件共 16 个对外/内部入口
 * 必须全部是 `suspend` + `serverTransaction {`，不得退回阻塞的同步事务；
 * 同时守卫 `AdminExportIdentityActivity.sessionsSummary` 走事务内助手
 * `countActiveRefreshSessionsBatchInTx`，避免在 `serverTransaction` 内嵌套新挂起事务。
 *
 * `isAccessTokenAllowed`、签发、轮换、版本号查询/推进、登出与管理端会话管理均位于
 * Ktor suspend 路由热路径；阻塞式事务会把 SQL 压在 Netty 事件循环线程上。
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
        assertTrue(access.contains("serverTransaction {"))
        assertEquals(0, BLOCKING_TRANSACTION.findAll(access).count(), "AuthTokenAccessCheck 不得再有阻塞事务")

        assertTrue(
            revoke.contains("suspend fun AuthTokenRepository.revoke("),
            "revoke 必须是 suspend 函数。",
        )
        assertTrue(
            revoke.contains("suspend fun AuthTokenRepository.revokeAndGetSession("),
            "revokeAndGetSession 必须是 suspend 函数。",
        )
        assertTrue(revoke.contains("serverTransaction {"))
        assertEquals(0, BLOCKING_TRANSACTION.findAll(revoke).count(), "AuthTokenRevocation 不得再有阻塞事务")
    }

    @Test
    fun `remaining auth token cluster entries use suspended IO transactions`() {
        val targets = listOf(
            "AuthTokenIssuing.kt" to listOf("issueRefreshToken"),
            "AuthTokenRotation.kt" to listOf("rotateIfEligible"),
            "AuthTokenVersioning.kt" to listOf("getAccessTokenVersion", "rotateAccessTokenVersion"),
            "AuthTokenAccessRevocation.kt" to listOf(
                "revokeAccessToken",
                "revokeAccessTokenFromAuthorizationHeader",
            ),
            "AuthTokenSessionQueries.kt" to listOf(
                "listActiveRefreshSessions",
                "countActiveRefreshSessions",
                "countActiveRefreshSessionsBatch",
            ),
            "AuthTokenSessionRevocation.kt" to listOf(
                "revokeSession",
                "revokeByHashPrefixWithSessions",
            ),
            "AuthTokenCleanup.kt" to listOf("deleteExpired"),
        )

        targets.forEach { (fileName, functions) ->
            val source = locate("src/main/kotlin/com/maodouchat/server/repository/$fileName").readText()
            val missingSuspend = functions.filterNot { name ->
                Regex("""suspend fun AuthTokenRepository\.$name\(""").containsMatchIn(source)
            }
            assertEquals(emptyList(), missingSuspend, "$fileName 这些入口必须是 suspend fun：$missingSuspend")
            assertTrue(
                SUSPENDED_IO_TRANSACTION.containsMatchIn(source),
                "$fileName 必须使用 serverTransaction {",
            )
            assertEquals(
                0,
                BLOCKING_TRANSACTION.findAll(source).count(),
                "$fileName 不得再有阻塞的同步事务",
            )
        }

        val sessionQueries = locate("src/main/kotlin/com/maodouchat/server/repository/AuthTokenSessionQueries.kt").readText()
        assertTrue(
            sessionQueries.contains("internal fun AuthTokenRepository.countActiveRefreshSessionsBatchInTx("),
            "AuthTokenSessionQueries 必须保留 countActiveRefreshSessionsBatchInTx 供外层事务复用。",
        )
        val exportSource = locate("src/main/kotlin/com/maodouchat/server/repository/AdminExportIdentityActivity.kt").readText()
        assertTrue(
            exportSource.contains("authTokenRepo.countActiveRefreshSessionsBatchInTx("),
            "AdminExportIdentityActivity.sessionsSummary 必须调用 countActiveRefreshSessionsBatchInTx 避免嵌套挂起事务。",
        )
        assertEquals(
            false,
            exportSource.contains("authTokenRepo.countActiveRefreshSessionsBatch("),
            "AdminExportIdentityActivity.sessionsSummary 不得在 serverTransaction 内嵌套 countActiveRefreshSessionsBatch。",
        )
    }

    @Test
    fun `auth token access check internal ws guard uses suspended IO transaction`() {
        val access = locate("src/main/kotlin/com/maodouchat/server/repository/AuthTokenAccessCheck.kt").readText()
        assertTrue(
            access.contains("internal suspend fun AuthTokenRepository.checkWsSession("),
            "checkWsSession 必须是 suspend 函数。",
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
