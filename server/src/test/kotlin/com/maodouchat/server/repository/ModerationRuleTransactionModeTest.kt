package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫风控规则 CRUD 的事务模式：`ModerationRuleCrud.kt` 里的 5 个入口必须是
 * `suspend` + `newSuspendedTransaction(Dispatchers.IO)`，不得退回阻塞 `transaction {}`。
 *
 * 这 5 个入口被 `/api/admin/moderation-rules*` 管理端路由直接调用，阻塞式事务会把
 * 管理端请求的 SQL 压在 Netty 事件循环线程上。
 */
class ModerationRuleTransactionModeTest {

    @Test
    fun `moderation rule CRUD uses suspended IO transactions`() {
        val code = stripComments(
            locate("src/main/kotlin/com/maodouchat/server/repository/ModerationRuleCrud.kt").readText()
        )

        val entries = listOf("getRules", "ruleExists", "updateRule", "createRule", "deleteRule")
        val offenders = entries.filterNot { name ->
            Regex("suspend fun ModerationRuleRepository\\.$name\\(").containsMatchIn(code)
        }
        assertEquals(emptyList(), offenders, "这些入口必须改成 suspend fun：$offenders")

        val blocking = Regex("""\btransaction[ \t]*[({]""").findAll(code).count()
        assertEquals(0, blocking, "ModerationRuleCrud 不得再有阻塞 transaction {")
        assertTrue(
            Regex("newSuspendedTransaction\\(Dispatchers\\.IO\\)").findAll(code).count() >= 5,
            "5 个入口都应使用 newSuspendedTransaction(Dispatchers.IO)",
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

    private fun stripComments(text: String): String {
        val out = StringBuilder(text.length)
        var state = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val n = if (i + 1 < text.length) text[i + 1] else ' '
            when (state) {
                0 -> when {
                    c == '/' && n == '/' -> { state = 1; i++ }
                    c == '/' && n == '*' -> { state = 2; i++ }
                    c == '"' -> { state = 3; out.append(c) }
                    c == '\'' -> { state = 4; out.append(c) }
                    else -> out.append(c)
                }
                1 -> if (c == '\n') { state = 0; out.append(c) }
                2 -> if (c == '*' && n == '/') { state = 0; i++ }
                3 -> {
                    out.append(c)
                    if (c == '\\') { out.append(n); i++ } else if (c == '"') state = 0
                }
                4 -> {
                    out.append(c)
                    if (c == '\\') { out.append(n); i++ } else if (c == '\'') state = 0
                }
            }
            i++
        }
        return out.toString()
    }
}
