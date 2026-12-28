package com.maodouchat.server.service

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫动态写命令与图片占用服务簇的事务模式：
 * 5 个文件全部写/图片入口必须为 `suspend fun` + `serverTransaction {`，阻塞版 `transaction {` 归零；
 * 图片占用互斥改用 `Mutex.withLock` 而非跨事务 `synchronized(imageClaimLock)`；
 * 举报处置回调必须调用 `InTx` 变体并在提交后清理磁盘文件。
 */
class PostCommandTransactionModeTest {

    @Test
    fun `every post command and image claim entry uses a suspended IO transaction`() {
        val targets = listOf(
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/service/PostCommandWrite.kt",
                prefixPattern = "internal suspend fun PostCommandService\\.",
                functions = listOf("createPost", "updatePost", "trimImageMetaIfNeeded"),
                expectedServerTransactions = 3,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/service/PostCommandComment.kt",
                prefixPattern = "internal suspend fun PostCommandService\\.",
                functions = listOf("deleteCommentForModeration", "deleteCommentForUser", "updateCommentForUser"),
                expectedServerTransactions = 3,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/service/PostCommandDeletion.kt",
                prefixPattern = "internal suspend fun PostCommandService\\.",
                functions = listOf("deletePost", "deletePostForModeration", "deleteAllPostsForAuthor"),
                expectedServerTransactions = 3,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/service/PostImageClaims.kt",
                prefixPattern = "internal suspend fun PostCommandService\\.",
                functions = listOf("findPostIdByImageFilename", "deleteUnclaimedPostImage", "allReferencedImageFilenames", "deleteStaleUnreferencedImages"),
                expectedServerTransactions = 3,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/PostRepository.kt",
                prefixPattern = "suspend fun ",
                functions = listOf(
                    "createPost",
                    "deletePost",
                    "updatePost",
                    "deletePostForModeration",
                    "deleteCommentForModeration",
                    "deleteCommentForUser",
                    "updateCommentForUser",
                    "findPostIdByImageFilename",
                    "deleteUnclaimedPostImage",
                    "allReferencedImageFilenames",
                    "deleteStaleUnreferencedImages",
                    "deleteAllPostsForAuthor",
                    "addComment",
                ),
                expectedServerTransactions = 1,
            ),
        )

        var totalSuspended = 0
        targets.forEach { target ->
            val source = locate(target.relative).readText()
            val missingSuspend = target.functions.filterNot { name ->
                Regex("""${target.prefixPattern}$name\(""").containsMatchIn(source)
            }
            assertEquals(emptyList(), missingSuspend, "${target.relative} 缺少 suspend fun：$missingSuspend")
            assertEquals(
                0,
                BLOCKING_TRANSACTION.findAll(source).count(),
                "${target.relative} 不得再使用阻塞版 transaction {",
            )
            val suspendedCount = SUSPENDED_IO_TRANSACTION.findAll(source).count()
            assertEquals(
                target.expectedServerTransactions,
                suspendedCount,
                "${target.relative} 的 serverTransaction { 数量不符",
            )
            totalSuspended += suspendedCount
        }
        assertEquals(13, totalSuspended, "动态写命令与图片占用簇应共含 13 处 serverTransaction {")
    }

    @Test
    fun `image claim coordination uses coroutine Mutex and avoids nested transactions`() {
        val service = locate("src/main/kotlin/com/maodouchat/server/service/PostCommandService.kt").readText()
        assertTrue(service.contains("internal val imageClaimMutex = Mutex()"))
        assertFalse(service.contains("imageClaimLock = Any()"))

        val lockedFiles = listOf(
            "src/main/kotlin/com/maodouchat/server/service/PostCommandWrite.kt",
            "src/main/kotlin/com/maodouchat/server/service/PostCommandDeletion.kt",
            "src/main/kotlin/com/maodouchat/server/service/PostImageClaims.kt",
        )
        lockedFiles.forEach { relative ->
            val source = locate(relative).readText()
            assertFalse(source.contains("synchronized(imageClaimLock)"), "$relative 不得再使用 synchronized(imageClaimLock)")
            assertTrue(source.contains("imageClaimMutex.withLock"), "$relative 应使用 imageClaimMutex.withLock")
        }

        val claimsSource = locate("src/main/kotlin/com/maodouchat/server/service/PostImageClaims.kt").readText()
        val deleteUnclaimedBody = claimsSource.substringAfter("suspend fun PostCommandService.deleteUnclaimedPostImage")
            .substringBefore("internal suspend fun PostCommandService.allReferencedImageFilenames")
        assertTrue(deleteUnclaimedBody.contains("findPostIdByImageFilenameInTx("))
        assertFalse(deleteUnclaimedBody.contains("findPostIdByImageFilename("))
    }

    @Test
    fun `report moderation routes use in-transaction delete helpers and post-commit image cleanup`() {
        val routes = listOf(
            "src/main/kotlin/com/maodouchat/server/plugins/ModeratorReviewActionRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/admin/routes/AdminReportActionRoutes.kt",
        )
        routes.forEach { relative ->
            val source = locate(relative).readText()
            assertTrue(source.contains("postRepo.deletePostForModerationInTx("), "$relative 应使用 deletePostForModerationInTx")
            assertTrue(source.contains("postRepo.deleteCommentForModerationInTx("), "$relative 应使用 deleteCommentForModerationInTx")
            assertTrue(source.contains("postRepo.cleanupDeletedPostImages("), "$relative 应在事务提交后清理动态图片")
            assertFalse(source.contains("postRepo.deletePostForModeration("), "$relative 不得在回调内调挂起版 deletePostForModeration")
            assertFalse(source.contains("postRepo.deleteCommentForModeration("), "$relative 不得在回调内调挂起版 deleteCommentForModeration")
            assertTrue(source.contains("storyRepo.deleteStoryForModerationInTx("), "$relative 应使用 deleteStoryForModerationInTx")
            assertTrue(source.contains("storyRepo.cleanupDeletedStoryMedia("), "$relative 应在事务提交后清理限时动态媒体")
        }
    }

    private data class TargetSpec(
        val relative: String,
        val prefixPattern: String,
        val functions: List<String>,
        val expectedServerTransactions: Int,
    )

    private fun locate(relative: String): File {
        val candidates = listOf(File(relative), File("server", relative))
        return candidates.firstOrNull { candidate -> candidate.isFile }
            ?: fail("找不到源码文件 $relative，尝试路径：${candidates.map { candidate -> candidate.absolutePath }}")
    }

    private companion object {
        val BLOCKING_TRANSACTION = Regex("""(?<![A-Za-z0-9_])transaction\s*(?:\([^)]*\))?\s*\{""")
        val SUSPENDED_IO_TRANSACTION = Regex("""\bserverTransaction\s*\{""")
    }
}
