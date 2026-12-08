package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 好友链族（列表/删除/请求收发/同意拒绝取消）的挂起事务棘轮。
 *
 * `/api/friends` 与 `/api/friends/requests/...` 都是 Ktor suspend handler 直接调用；
 * 目标入口退回阻塞 `transaction {` 会把 SQL 重新压回 Netty 事件循环。
 */
class FriendRequestTransactionModeTest {

    @Test
    fun `friendships list and remove are suspended`() {
        assertSuspended(
            relative = "src/main/kotlin/com/maodouchat/server/repository/Friendships.kt",
            entries = listOf("listFriends", "removeFriend"),
        )
    }

    @Test
    fun `friend request queries are suspended`() {
        assertSuspended(
            relative = "src/main/kotlin/com/maodouchat/server/repository/FriendRequestQueries.kt",
            entries = listOf("listIncoming", "listOutgoing"),
        )
    }

    @Test
    fun `friend request responses are suspended`() {
        assertSuspended(
            relative = "src/main/kotlin/com/maodouchat/server/repository/FriendRequestResponding.kt",
            entries = listOf("acceptRequest", "rejectRequest"),
        )
    }

    @Test
    fun `friend request issuing is suspended`() {
        assertSuspended(
            relative = "src/main/kotlin/com/maodouchat/server/repository/FriendRequestIssuing.kt",
            entries = listOf("sendRequest", "cancelRequest"),
        )
    }

    private fun assertSuspended(relative: String, entries: List<String>) {
        val code = locate(relative).readText()
        val offenders = entries.filterNot { name ->
            Regex("""suspend fun FriendRepository\.$name\(""").containsMatchIn(code)
        }
        assertEquals(emptyList(), offenders, "$relative 这些入口必须改成 suspend fun：$offenders")

        entries.forEach { name ->
            val body = functionBody(code, "fun FriendRepository.$name(")
            assertEquals(
                0,
                BLOCKING_TRANSACTION.findAll(body).count(),
                "$relative 的 $name 不得再出现阻塞 transaction {。",
            )
            assertTrue(
                Regex("""\bserverTransaction\s*\{""").containsMatchIn(body),
                "$relative 的 $name 应使用 serverTransaction {",
            )
        }
    }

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
