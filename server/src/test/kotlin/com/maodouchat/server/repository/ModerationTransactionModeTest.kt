package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 第 21 轮源码棘轮：举报/审核链的三个 repository 文件不得再出现阻塞 `transaction {`。
 *
 * `ModerationRuleEvaluation.evaluate` 位于发帖/评论热路径，`ReportWorkflowQueries`
 * 与 `ReportModeration` 位于审核操作路径；它们都已在事件循环之外的 IO 事务里执行。
 */
class ModerationTransactionModeTest {

    @Test
    fun `report workflow queries are suspended and transaction-free`() {
        val source = locate("src/main/kotlin/com/maodouchat/server/repository/ReportWorkflowQueries.kt").readText()
        listOf("getMyReports", "getReport", "getReports").forEach { name ->
            val body = functionBody(source, name)
            assertNoBlockingTransactions("ReportWorkflowQueries.kt::$name", body)
            assertTrue("serverTransaction {" in body, "$name 必须使用 serverTransaction")
        }
        // purgeResolvedOlderThan 是维护循环入口，不在本轮切换清单内。
    }

    @Test
    fun `report moderation entries are suspended and transaction-free`() {
        val source = locate("src/main/kotlin/com/maodouchat/server/repository/ReportModeration.kt").readText()
        listOf("updateReportStatus", "executeActionAfterBusinessSuccess", "markActionTaken").forEach { name ->
            val body = functionBody(source, name)
            assertNoBlockingTransactions("ReportModeration.kt::$name", body)
            assertTrue("serverTransaction {" in body, "$name 必须使用 serverTransaction")
        }
        assertTrue(".forUpdate()" in source, "处置仍必须在行锁内完成，防并发双处置")
    }

    @Test
    fun `moderation rule evaluate is suspended and transaction-free`() {
        val source = locate("src/main/kotlin/com/maodouchat/server/repository/ModerationRuleEvaluation.kt").readText()
        assertTrue(
            Regex("""\bsuspend\s+fun\s+ModerationRuleRepository\.evaluate\(""").containsMatchIn(source),
            "evaluate 必须是 suspend fun（发帖/评论热路径）",
        )
        val body = functionBody(source, "ModerationRuleRepository", "evaluate")
        assertNoBlockingTransactions("ModerationRuleEvaluation.kt::evaluate", body)
        assertEquals(
            2,
            Regex("""\bserverTransaction[ \t]*\{""").findAll(body).count(),
            "规则读取与风险事件写入都应使用 serverTransaction",
        )
    }

    /** 截取 `[suspend] fun ReportWorkflow.<name>(` 起至下一个顶层 `fun`/`suspend fun` 之前的源码。 */
    private fun functionBody(source: String, name: String): String = functionBody(source, "ReportWorkflow", name)

    private fun functionBody(source: String, receiver: String, name: String): String {
        val start = Regex("""\bsuspend\s+fun\s+$receiver\.$name\(""").find(source)?.range?.first
            ?: fail("找不到 $receiver.$name")
        val next = Regex("""\n(?:suspend )?fun\s""").find(source, start + 1)?.range?.first ?: source.length
        return source.substring(start, next)
    }

    private fun assertNoBlockingTransactions(file: String, source: String) {
        assertEquals(
            0,
            Regex("""\btransaction[ \t]*\{""").findAll(source).count(),
            "$file 不得再出现阻塞 transaction {",
        )
    }

    private fun locate(relative: String): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            File(dir, relative).takeIf(File::isFile)?.let { return it }
            File(dir, "server/$relative").takeIf(File::isFile)?.let { return it }
            dir = dir.parentFile
        }
        fail("找不到 $relative（从 user.dir=${System.getProperty("user.dir")} 向上查找均失败）")
    }
}
