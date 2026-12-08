package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 会话单查簇的挂起事务棘轮。
 *
 * `/api/chats/{id}` 直接跑在 Ktor Netty 事件循环协程上；`ConversationQueryLookups` 的四个入口
 * 一旦退回阻塞 `transaction {`，SQL 的 socket read 就会重新压回事件循环线程。
 * 行为安全网见 [com.maodouchat.server.ConversationQueryRouteBehaviorTest]。
 */
class ConversationQueryLookupsTransactionModeTest {

    @Test
    fun `conversation query lookups are fully suspended`() {
        val relative = "src/main/kotlin/com/maodouchat/server/repository/ConversationQueryLookups.kt"
        val code = locate(relative).readText()
        val entries = listOf(
            "getGroupInviteTokenState",
            "getById",
            "getForParticipant",
            "shareConversation",
        )
        val offenders = entries.filterNot { name ->
            Regex("""suspend fun ConversationQueryRepository\.$name\(""").containsMatchIn(code)
        }
        assertEquals(emptyList(), offenders, "$relative 这些入口必须改成 suspend fun：$offenders")

        entries.forEach { name ->
            val body = functionBody(code, "fun ConversationQueryRepository.$name(")
            assertEquals(
                0,
                BLOCKING_TRANSACTION.findAll(body).count(),
                "$relative 的 $name 不得再出现阻塞 transaction {——那会卡住 Netty 事件循环。",
            )
            assertTrue(
                Regex("""\bserverTransaction\s*\{""").containsMatchIn(body),
                "$relative 的 $name 应使用 serverTransaction {",
            )
        }
    }

    /** 从声明处数大括号截出函数体，避免把同文件其它仍为阻塞 API 的函数算进来。 */
    private fun functionBody(code: String, signaturePrefix: String): String {
        val start = code.indexOf(signaturePrefix)
        if (start < 0) fail("找不到函数声明 $signaturePrefix")
        val brace = code.indexOf('{', start)
        if (brace < 0) fail("函数 $signaturePrefix 没有函数体")
        var depth = 0
        for (index in brace until code.length) {
            when (code[index]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return code.substring(start, index + 1)
                }
            }
        }
        fail("函数 $signaturePrefix 的大括号不配对")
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
