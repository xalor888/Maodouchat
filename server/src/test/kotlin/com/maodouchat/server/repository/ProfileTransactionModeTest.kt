package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫资料域的事务模式：`ProfileService` 的六个入口与 `UserRepositorySocial` 的六个门面
 * 必须是 suspend 且事务走 `serverTransaction`，不得退回阻塞的同步事务。
 *
 * 设置页改资料、换头像、抢注用户名都是高频轻量写；阻塞事务会把 SQL 跑在 Netty 事件循环
 * 线程上。棘轮只数总量，数不出「这个文件改对了又退回去」，所以单钉这两处。
 */
class ProfileTransactionModeTest {

    @Test
    fun `profile service and facades stay suspended on serverTransaction`() {
        val service = locate("src/main/kotlin/com/maodouchat/server/service/ProfileService.kt").readText()
        listOf(
            "suspend fun updateProfile(",
            "suspend fun replaceAvatar(",
            "suspend fun isCurrentAvatarUrl(",
            "suspend fun findByUsername(",
            "suspend fun setUsername(",
            "suspend fun clearUsername(",
        ).forEach { signature ->
            assertTrue(service.contains(signature), "ProfileService 缺少挂起入口：$signature")
        }
        assertTrue(service.contains("serverTransaction {"), "ProfileService 必须用 serverTransaction {")
        assertTrue(
            !BLOCKING_TRANSACTION.containsMatchIn(service),
            "ProfileService 不得退回阻塞的同步事务——那会卡住 Netty 事件循环。",
        )

        val facades = locate("src/main/kotlin/com/maodouchat/server/repository/UserRepositorySocial.kt").readText()
        listOf(
            "suspend fun UserRepository.updateProfile(",
            "suspend fun UserRepository.replaceAvatar(",
            "suspend fun UserRepository.isCurrentAvatarUrl(",
            "suspend fun UserRepository.findByUsername(",
            "suspend fun UserRepository.setUsername(",
            "suspend fun UserRepository.clearUsername(",
        ).forEach { signature ->
            assertTrue(facades.contains(signature), "UserRepositorySocial 缺少挂起门面：$signature")
        }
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
