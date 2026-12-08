package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 第 18 轮源码棘轮：Bot 消息写入/编辑/删除/表情/置顶/星标入口必须是 `suspend` +
 * `serverTransaction {`，不得退回阻塞的同步事务。
 *
 * 这些入口全部由 Bot 路由的 suspend handler 直接调用；阻塞事务会把 SQL 的 socket read
 * 压在 Netty 事件循环线程上（第 17 轮已把只读簇和好友链切走）。
 * 行为安全网见 [ServiceMessageWriteBehaviorTest]。
 */
class ServiceMessageWriteTransactionModeTest {

    @Test
    fun `service message publishing insert is suspended`() {
        assertSuspended(
            "src/main/kotlin/com/maodouchat/server/repository/ServiceMessagePublishing.kt",
            listOf("insert", "publish"),
        )
    }

    @Test
    fun `service message mutations are suspended`() {
        assertSuspended(
            "src/main/kotlin/com/maodouchat/server/repository/ServiceMessageMutations.kt",
            listOf("editOwn", "deleteOwn", "setReaction"),
        )
    }

    @Test
    fun `pinned message writes are suspended`() {
        assertSuspended(
            "src/main/kotlin/com/maodouchat/server/repository/PinnedMessageWrite.kt",
            listOf("toggle", "clearAll"),
        )
    }

    @Test
    fun `star message repository writes are suspended`() {
        assertSuspended(
            "src/main/kotlin/com/maodouchat/server/repository/StarMessageRepository.kt",
            listOf("toggleStar", "getStarredMessages"),
        )
    }

    private fun assertSuspended(relative: String, entries: List<String>) {
        val code = locate(relative).readText()
        val missing = entries.filterNot { name ->
            Regex("""suspend fun (ServiceMessageRepository|PinnedMessageRepository)?\.?$name\(""")
                .containsMatchIn(code) ||
                Regex("""suspend fun $name\(""").containsMatchIn(code)
        }
        assertEquals(emptyList(), missing, "$relative 这些入口必须改成 suspend fun：$missing")

        entries.forEach { name ->
            val body = functionBody(code, name)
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

    /** 从 `fun <name>(` 或 `fun Receiver.<name>(` 声明处按大括号截出函数体。 */
    private fun functionBody(code: String, name: String): String {
        val signature = Regex("""(suspend )?fun (\w+\.)?$name\(""").find(code)
            ?: fail("找不到函数声明 $name")
        val start = signature.range.first
        val brace = code.indexOf('{', start)
        if (brace < 0) fail("函数 $name 没有函数体")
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
        fail("函数 $name 的大括号不配对")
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
