package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 用户资料读取家族的挂起事务棘轮。
 *
 * `/api/users/me`、`/api/users/{id}`、`/api/users/me/public` 都是 Ktor suspend handler
 * 直接调用的热读路径；这些函数一旦退回阻塞 `transaction {`，SQL 就会压回 Netty
 * 事件循环线程。行为安全网见 [UserRepositoryQueryBehaviorTest] 与
 * `PublicProfilePrivacyRouteTest` / `PresenceVisibilityBatchTest`。
 */
class UserRepositoryQueryTransactionModeTest {

    @Test
    fun `user query read family is fully suspended`() {
        assertSuspended(
            relative = "src/main/kotlin/com/maodouchat/server/repository/UserRepositoryQueries.kt",
            receiver = "UserRepository",
            entries = listOf("getById", "getPublicMe", "getPublicById", "getAll", "searchUsers", "getByEmail"),
        )
    }

    @Test
    fun `presence visibility read is fully suspended`() {
        assertSuspended(
            relative = "src/main/kotlin/com/maodouchat/server/repository/UserRepositoryPresence.kt",
            receiver = "UserRepository",
            entries = listOf("shouldShowOnlineTo"),
        )
    }

    private fun assertSuspended(relative: String, receiver: String, entries: List<String>) {
        val code = locate(relative).readText()
        val offenders = entries.filterNot { name ->
            Regex("""suspend fun $receiver\.$name\(""").containsMatchIn(code)
        }
        assertEquals(emptyList(), offenders, "$relative 这些入口必须改成 suspend fun：$offenders")

        entries.forEach { name ->
            val body = functionBody(code, "fun $receiver.$name(")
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
