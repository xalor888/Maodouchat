package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫三块仓储的挂起事务模式：公告已读、用户标签赋值、风控事件。
 *
 * 这三个入口族都被 Ktor suspend handler 直接调用（公告已读确认、管理端用户标签、
 * 管理端风险事件、动态发布的风控引用挂接），
 * 用阻塞 `transaction {` 会把 SQL 压在 Netty 事件循环线程上。
 *
 * 与 [UserTagCrudTransactionModeTest] 同一口径：源码文本扫描，直接数 `transaction {`。
 */
class TagAnnouncementRiskTransactionModeTest {

    @Test
    fun `announcement ack repository is fully suspended`() {
        assertSuspended(
            relative = "src/main/kotlin/com/maodouchat/server/repository/AnnouncementAcks.kt",
            receiver = "AnnouncementRepository",
            entries = listOf("ackedAnnouncementIds", "isAckVisibleToUser", "markAcked", "ackedCount"),
        )
    }

    @Test
    fun `user tag assignment repository is fully suspended`() {
        assertSuspended(
            relative = "src/main/kotlin/com/maodouchat/server/repository/UserTagAssignment.kt",
            receiver = "UserTagRepository",
            entries = listOf(
                "listUsersByTag", "assignTags", "detachTag",
                "userAssignments", "userTagIds", "riskAssignments",
            ),
        )
    }

    @Test
    fun `moderation risk events repository is fully suspended`() {
        assertSuspended(
            relative = "src/main/kotlin/com/maodouchat/server/repository/ModerationRiskEvents.kt",
            receiver = "ModerationRuleRepository",
            entries = listOf("getRiskEvents", "acknowledgeRiskEvent", "recordAiDecision", "attachReference"),
        )
    }

    private fun assertSuspended(relative: String, receiver: String, entries: List<String>) {
        val code = locate(relative).readText()

        val offenders = entries.filterNot { name ->
            Regex("""suspend fun $receiver\.$name\(""").containsMatchIn(code)
        }
        assertEquals(emptyList(), offenders, "$relative 这些入口必须改成 suspend fun：$offenders")

        assertEquals(
            0,
            BLOCKING_TRANSACTION.findAll(code).count(),
            "$relative 不得再有阻塞的同步事务——那会卡住 Netty 事件循环。",
        )
        assertTrue(
            Regex("""\bserverTransaction\s*\{""").findAll(code).count() >= entries.size,
            "$relative 的 ${entries.size} 个入口都应使用 serverTransaction {",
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
