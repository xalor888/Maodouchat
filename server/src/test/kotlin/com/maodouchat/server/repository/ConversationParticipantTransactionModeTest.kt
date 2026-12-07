package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫会话参与者只读边界的事务模式：`ConversationParticipantRepository` 的 12 个公开入口
 * 必须全部是 `suspend` + `newSuspendedTransaction(Dispatchers.IO)`，不得退回阻塞的同步事务。
 *
 * 这些入口是服务端最热的鉴权前置：`isParticipant` 单方法就有 116 个调用点，几乎每个
 * bot/群管理路由在落库前都要先问一次「这个主体在不在会话里」。阻塞式 `transaction {}`
 * 会把这条 SQL 跑在 Ktor handler 所在的 Netty 事件循环线程上，一段慢查询就卡住整条循环。
 *
 * 事务体内联的 `*InTx` 变体保持包内可见，供已经在事务里的调用方（`GroupMembershipReads`）
 * 复用，避免嵌套开事务；公开入口本身不再暴露 `transaction`。
 *
 * 直接扫源码原文而不剥注释：被扫文件注释里不含阻塞事务字样，也避免再多一份
 * `stripComments` 拷贝（项目有一条门禁冻结该助手函数的拷贝清单）。
 */
class ConversationParticipantTransactionModeTest {

    @Test
    fun `every participant entry uses a suspended IO transaction`() {
        val code = locate("src/main/kotlin/com/maodouchat/server/repository/ConversationParticipantRepository.kt").readText()

        val entries = listOf(
            "participantIds",
            "chatIdsForUser",
            "groupRevisionAndParticipantIds",
            "isParticipant",
            "chatType",
            "isChannelOwner",
            "groupMembershipSnapshotForDeletion",
            "memberRole",
            "isOwnerOrAdmin",
            "groupMembers",
            "mutedUntil",
            "isMuted",
        )
        val offenders = entries.filterNot { name ->
            Regex("suspend fun $name\\(").containsMatchIn(code)
        }
        assertEquals(emptyList(), offenders, "这些入口必须改成 suspend fun：$offenders")

        assertEquals(
            0,
            BLOCKING_TRANSACTION.findAll(code).count(),
            "ConversationParticipantRepository 不得再有阻塞的同步事务",
        )
        assertEquals(
            entries.size,
            SUSPENDED_IO_TRANSACTION.findAll(code).count(),
            "12 个入口应各自使用 newSuspendedTransaction(Dispatchers.IO)",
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
        val SUSPENDED_IO_TRANSACTION = Regex("""newSuspendedTransaction\(Dispatchers\.IO\)""")
    }
}
