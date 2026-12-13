package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 第 19 轮源码棘轮：bot 命令日志 / 鉴权 / 收件箱 / 生命周期四簇必须是 `suspend` +
 * `serverTransaction {`，不得退回阻塞的同步事务。
 *
 * 这些入口全部由 Bot 路由的 suspend handler 直接调用；`logCommand` 每个 bot 回调都会写一条
 * 审计，`authenticate` 每次 bot 请求都走，是剩余事件循环 JDBC 命中最密的簇。
 * 行为安全网见 [BotCommandLogsBehaviorTest]、[BotAuthInboxBehaviorTest]、[BotDeleteConcurrencyTest]。
 */
class BotClusterTransactionModeTest {

    @Test
    fun `command logs are suspended`() {
        assertSuspended(
            "src/main/kotlin/com/maodouchat/server/repository/BotCommandLogs.kt",
            listOf("logCommand", "listCommandLogs"),
            pairCount = 2,
        )
    }

    @Test
    fun `bot auth is suspended`() {
        assertSuspended(
            "src/main/kotlin/com/maodouchat/server/repository/BotAuth.kt",
            listOf("listByOwner", "authenticate", "get"),
            pairCount = 3,
        )
    }

    @Test
    fun `bot inbox is suspended`() {
        assertSuspended(
            "src/main/kotlin/com/maodouchat/server/repository/BotInbox.kt",
            listOf("countPendingUpdates", "getUpdates", "deleteUpdates"),
            pairCount = 3,
        )
        // enqueueUpdate 不在本轮清单里，但仍须留在事务内（阻断空写与淘汰越界）
        assertTrue(
            Regex("""\btransaction[ \t]*[({]""").findAll(
                locate("src/main/kotlin/com/maodouchat/server/repository/BotInbox.kt").readText()
            ).count() == 1,
            "BotInbox 只应剩下 enqueueUpdate 一处阻塞事务",
        )
    }

    @Test
    fun `bot lifecycle entries are suspended`() {
        assertSuspended(
            "src/main/kotlin/com/maodouchat/server/repository/BotLifecycleState.kt",
            listOf("setEnabled", "delete"),
            pairCount = 2,
        )
    }

    @Test
    fun `command log retention eviction stays inside the caller transaction`() {
        val eviction = locate("src/main/kotlin/com/maodouchat/server/repository/BotCommandLogRetention.kt").readText()
        assertEquals(
            0,
            BLOCKING_TRANSACTION.findAll(eviction).count(),
            "evictOldestCommandLogsLocked 必须由调用方事务承载，自己不得再开事务",
        )
    }

    private fun assertSuspended(relative: String, entries: List<String>, pairCount: Int) {
        val code = locate(relative).readText()
        val missing = entries.filterNot { name ->
            Regex("""suspend fun BotRepository\.$name\(""").containsMatchIn(code)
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
        assertTrue(
            Regex("""\bserverTransaction\s*\{""").findAll(code).count() >= pairCount,
            "$relative 应至少有 $pairCount 处 serverTransaction {",
        )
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
