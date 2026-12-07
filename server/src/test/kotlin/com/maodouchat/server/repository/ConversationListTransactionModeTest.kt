package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫 `/api/chats` 热路径的事务模式：`ConversationQueryRepository.listForUser` 必须走
 * [org.jetbrains.exposed.sql.transactions.experimental.newSuspendedTransaction]（切到
 * `Dispatchers.IO`），不得退回阻塞的 `transaction {}`。
 *
 * 为什么这条要有守卫：阻塞式 `transaction {}` 会把 SQL 跑在 Ktor handler 所在的 Netty 事件
 * 循环线程上，一段慢查询就能卡住该循环上的所有连接。棘轮测试只能数「还剩几处」，数不出
 * 「哪一处改对了又退回去」——所以这条单独钉住热路径。
 */
class ConversationListTransactionModeTest {

    @Test
    fun `listForUser uses a suspended IO transaction instead of a blocking one`() {
        val file = locateSource("src/main/kotlin/com/maodouchat/server/repository/ConversationQueryList.kt")
        val code = stripComments(file.readText())

        assertTrue(
            code.contains("suspend fun ConversationQueryRepository.listForUser"),
            "listForUser 必须是 suspend 函数；否则无法把事务切到 IO 调度器。",
        )
        assertTrue(
            code.contains("newSuspendedTransaction(Dispatchers.IO)"),
            "listForUser 必须用 newSuspendedTransaction(Dispatchers.IO) 承载事务。",
        )
        assertTrue(
            !BLOCKING_TRANSACTION.containsMatchIn(code),
            "listForUser 不得退回阻塞的 `transaction {`——那会卡住 Netty 事件循环。",
        )
    }

    private fun locateSource(relative: String): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            val candidate = File(dir, relative)
            if (candidate.isFile) return candidate
            val nested = File(dir, "server/$relative")
            if (nested.isFile) return nested
            dir = dir.parentFile
        }
        fail("找不到源码文件 $relative（从 user.dir=${System.getProperty("user.dir")} 向上查找均失败）")
    }

    /** 与 ServerArchitectureTest 同口径：剥掉注释，避免注释里的 `transaction {` 误判。 */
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

    private companion object {
        val BLOCKING_TRANSACTION = Regex("""\btransaction[ \t]*[({]""")
    }
}
