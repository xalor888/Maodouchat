package com.maodouchat.server.service

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫拉黑/可见性域的事务模式：所有公开入口必须是 `suspend` + `serverTransaction {`，
 * 不得退回阻塞的同步事务。
 *
 * 这族判定在每个请求里被反复命中（消息 fanout、动态可见性、通话准入、会话列表），
 * 阻塞式 `transaction {}` 会把 SQL 跑在 Ktor handler 所在的事件循环线程上。
 * 已在事务里的调用点（好友请求发起/受理等已持锁路径）走 `*InTx` 变体，不新开事务。
 *
 * 直接扫源码原文而不剥注释：被扫文件注释里不含阻塞事务字样，也避免再多一份
 * `stripComments` 拷贝（项目有一条门禁冻结该助手函数的拷贝清单）。
 */
class BlockQueryTransactionModeTest {

    @Test
    fun `block domain entries use suspended transactions and keep in-tx variants`() {
        val files = listOf(
            "service/BlockUserQueries.kt",
            "service/BlockUserMutations.kt",
            "repository/UserRepositorySocial.kt",
        )
        val code = files.joinToString("\n") { locate("src/main/kotlin/com/maodouchat/server/$it").readText() }

        val suspendedEntries = listOf(
            "BlockService.getBlockedUsers",
            "BlockService.hasBlocked",
            "BlockService.isBlockedEitherWay",
            "BlockService.blockedEitherWayIds",
            "BlockService.hasBlockedPair",
            "BlockService.blockUser",
            "BlockService.unblockUser",
            "UserRepository.getBlockedUserDetails",
        )
        val offenders = suspendedEntries.filterNot { entry ->
            Regex("""suspend fun ${Regex.escape(entry)}\(""").containsMatchIn(code)
        }
        assertEquals(emptyList(), offenders, "这些入口必须改成 suspend fun：$offenders")

        assertEquals(
            0,
            BLOCKING_TRANSACTION.findAll(code).count(),
            "拉黑域不得再有阻塞的同步事务",
        )
        assertEquals(
            suspendedEntries.size,
            SUSPENDED_IO_TRANSACTION.findAll(code).count(),
            "8 个公开入口应各自使用 serverTransaction {",
        )

        // 已持锁路径的同步复用入口必须保留，否则调用方会被迫嵌套开事务。
        assertTrue(
            code.contains("internal fun BlockService.isBlockedEitherWayInTx("),
            "好友请求等已持锁路径依赖同步的 isBlockedEitherWayInTx",
        )
        assertTrue(
            code.contains("internal fun BlockService.blockedEitherWayIdsInTx("),
            "fanout 已持锁路径依赖同步的 blockedEitherWayIdsInTx",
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
