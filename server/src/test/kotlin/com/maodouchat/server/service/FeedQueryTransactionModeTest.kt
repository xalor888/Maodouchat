package com.maodouchat.server.service

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * 守卫动态/评论只读边界的事务模式：`FeedQueryService` 的 13 个读入口必须全部是
 * `suspend` + `newSuspendedTransaction(Dispatchers.IO)`，不得退回阻塞的同步事务。
 *
 * 这些入口是 Explore 动态流的读路径（feed / 单条 / 作者聚合 / 评论线程 / 可见性判定），
 * 共约 64 个路由调用点。阻塞式 `transaction {}` 会把 SQL 跑在 Ktor handler 所在的
 * Netty 事件循环线程上，慢查询会整段饿死循环（与第 3 轮会话参与者边界同一类问题）。
 *
 * 事务体内联的 `getPostByIdInTx` / `getCommentByIdInTx` / `getCommentPostIdInTx` 保持
 * 包内可见，供已经在事务里的写路径（发帖/改帖/评论回读、举报处置回调）复用，避免嵌套开事务。
 *
 * 直接扫源码原文而不剥注释：被扫文件注释里不含阻塞事务字样，也避免再多一份
 * `stripComments` 拷贝（项目有一条门禁冻结该助手函数的拷贝清单）。
 */
class FeedQueryTransactionModeTest {

    @Test
    fun `every feed read entry uses a suspended IO transaction`() {
        val files = listOf(
            "service/FeedPostReads.kt",
            "service/FeedPostVisibility.kt",
            "service/FeedCommentLookups.kt",
            "service/FeedCommentThreads.kt",
        )
        val entries = listOf(
            "getFeed",
            "getPostById",
            "getPostsByAuthor",
            "canView",
            "isAuthor",
            "getPostAuthorId",
            "exists",
            "getCommentAuthorId",
            "getCommentPostId",
            "getCommentById",
            "getComment",
            "getComments",
            "listPostLikers",
        )
        val code = files.joinToString("\n") { locate("src/main/kotlin/com/maodouchat/server/$it").readText() }

        val offenders = entries.filterNot { name -> Regex("suspend fun FeedQueryService\\.$name\\(").containsMatchIn(code) }
        assertEquals(emptyList(), offenders, "这些入口必须改成 suspend fun：$offenders")

        assertEquals(
            0,
            BLOCKING_TRANSACTION.findAll(code).count(),
            "Feed 读模型不得再有阻塞的同步事务",
        )
        assertEquals(
            entries.size,
            SUSPENDED_IO_TRANSACTION.findAll(code).count(),
            "13 个读入口应各自使用 newSuspendedTransaction(Dispatchers.IO)",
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
        val SUSPENDED_IO_TRANSACTION = Regex("""newSuspendedTransaction\(Dispatchers\.IO\)""")
    }
}
