package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫 push token 域的事务模式：`PushTokenRepository` 的所有入口必须走
 * `serverTransaction`（`Dispatchers.IO` + 显式绑定 Database），不得退回阻塞的同步事务。
 *
 * `/api/users/push-tokens` 在登录、换机、每台 Android 设备启动时都会命中；阻塞事务会把
 * SQL 跑在 Netty 事件循环线程上，一次唯一索引冲突重试就能卡住该循环上的全部连接。
 * 棘轮测试只数「还剩几处」，数不出某处「改对了又退回去」，所以单钉这个文件。
 */
class PushTokenTransactionModeTest {

    @Test
    fun `all public entries are suspend and use serverTransaction`() {
        val code = locate("src/main/kotlin/com/maodouchat/server/repository/PushTokenRepository.kt").readText()

        listOf(
            "suspend fun register(",
            "suspend fun getForUser(",
            "suspend fun getForUsers(",
            "suspend fun listUserIds(",
            "suspend fun remove(",
            "suspend fun removeAllForUser(",
            "suspend fun removeForAuthSession(",
            "suspend fun removeToken(",
        ).forEach { signature ->
            assertTrue(code.contains(signature), "PushTokenRepository 缺少挂起入口：$signature")
        }
        assertTrue(
            code.contains("serverTransaction {"),
            "PushTokenRepository 必须用 serverTransaction { 承载事务。",
        )
        assertTrue(
            !BLOCKING_TRANSACTION.containsMatchIn(code),
            "PushTokenRepository 不得退回阻塞的同步事务——那会卡住 Netty 事件循环。",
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
