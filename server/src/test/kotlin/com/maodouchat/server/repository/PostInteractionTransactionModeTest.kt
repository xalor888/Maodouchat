package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫动态/评论点赞的事务模式：入口必须是 `suspend` + `serverTransaction {`。
 *
 * 点赞路由（`POST /api/posts/{id}/like`、评论点赞）在 Netty 事件循环上直接调用这些函数，
 * 阻塞式 `transaction {` 会把 SQL 压在事件循环线程上。切到 `serverTransaction` 后
 * 事务跑在 `Dispatchers.IO`，等待期间事件循环继续服务其他连接。
 *
 * 直接扫源码原文而不剥注释：被扫文件注释里不含阻塞事务字样。
 */
class PostInteractionTransactionModeTest {

    @Test
    fun `post like actions use suspended IO transactions`() {
        val code = locate("src/main/kotlin/com/maodouchat/server/service/PostLikeActions.kt").readText()

        assertTrue(
            code.contains("suspend fun PostInteractionService.likePost(postId: String, userId: String): Boolean"),
            "likePost 必须是 suspend 函数。",
        )
        assertTrue(
            code.contains("suspend fun PostInteractionService.unlikePost(postId: String, userId: String): Boolean"),
            "unlikePost 必须是 suspend 函数。",
        )
        assertTrue(
            Regex("""\bserverTransaction\s*\{""").findAll(code).count() >= 4,
            "likePost（含唯一冲突重试）/ hasLiked / unlikePost 都应使用 serverTransaction {",
        )
        assertEquals(0, BLOCKING_TRANSACTION.findAll(code).count(), "PostLikeActions 不得再有阻塞事务")
    }

    @Test
    fun `comment like actions use suspended IO transactions`() {
        val code = locate("src/main/kotlin/com/maodouchat/server/service/CommentLikeActions.kt").readText()

        assertTrue(
            code.contains("suspend fun PostInteractionService.likeComment("),
            "likeComment 必须是 suspend 函数。",
        )
        assertTrue(
            code.contains("suspend fun PostInteractionService.unlikeComment("),
            "unlikeComment 必须是 suspend 函数。",
        )
        assertTrue(
            Regex("""\bserverTransaction\s*\{""").findAll(code).count() >= 4,
            "likeComment（含唯一冲突重试）/ unlikeComment / purgeOrphanedCommentLikes 都应使用 serverTransaction {",
        )
        assertEquals(0, BLOCKING_TRANSACTION.findAll(code).count(), "CommentLikeActions 不得再有阻塞事务")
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
