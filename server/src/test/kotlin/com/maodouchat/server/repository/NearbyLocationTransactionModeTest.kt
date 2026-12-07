package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫位置分享生命周期的事务模式：`NearbyLocationLifecycle.kt` 的
 * `updateLocation` / `stopSharing` / `getStatus` 必须是 `suspend` +
 * `newSuspendedTransaction(Dispatchers.IO)`，不得退回阻塞的同步事务。
 *
 * 三个入口被 `/api/nearby*` 路由直接调用，阻塞式事务会把 SQL 压在 Netty 事件循环线程上。
 * `updateLocation` 的「唯一冲突后在新事务重试」也依赖每个事务都在 IO 调度器上独立执行。
 *
 * 直接扫源码原文而不剥注释：被扫文件注释里不含阻塞事务字样，也避免再多一份
 * `stripComments` 拷贝（项目有一条门禁冻结该助手函数的拷贝清单）。
 */
class NearbyLocationTransactionModeTest {

    @Test
    fun `nearby location lifecycle uses suspended IO transactions`() {
        val code = locate("src/main/kotlin/com/maodouchat/server/repository/NearbyLocationLifecycle.kt").readText()

        val entries = listOf("updateLocation", "stopSharing", "getStatus")
        val offenders = entries.filterNot { name ->
            Regex("suspend fun NearbyRepository\\.$name\\(").containsMatchIn(code)
        }
        assertEquals(emptyList(), offenders, "这些入口必须改成 suspend fun：$offenders")

        assertEquals(
            0,
            BLOCKING_TRANSACTION.findAll(code).count(),
            "NearbyLocationLifecycle 不得再有阻塞的同步事务",
        )
        assertTrue(
            Regex("newSuspendedTransaction\\(Dispatchers\\.IO\\)").findAll(code).count() >= 4,
            "三个入口 + updateLocation 的唯一冲突重试都应使用 newSuspendedTransaction(Dispatchers.IO)",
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
