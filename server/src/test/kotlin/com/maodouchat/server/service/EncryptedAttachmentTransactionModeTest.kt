package com.maodouchat.server.service

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫 B07 加密附件与上传会话簇的事务模式：
 * 4 个服务文件共 12 个入口必须全部是 `suspend` + `serverTransaction {`，
 * 且 `UploadSessionCreation.kt` 必须使用 `withSerializationRetrySuspend`；
 * 同时守卫 `EncryptedAttachmentRepository`、`MediaReferenceService`、`OrphanGcJob` 与
 * `AttachmentShared.removeUncommittedAndDeleteBlob` 保持 `suspend`。
 */
class EncryptedAttachmentTransactionModeTest {

    @Test
    fun `every attachment commit and upload session entry uses a suspended IO transaction`() {
        val targets = listOf(
            Triple(
                "src/main/kotlin/com/maodouchat/server/service/AttachmentCommitService.kt",
                listOf("get", "allIds", "isBoundToLiveMessage", "deleteExpired", "deleteForMessage", "deleteForUploader"),
                "suspend fun ",
            ),
            Triple(
                "src/main/kotlin/com/maodouchat/server/service/UploadSessionQuota.kt",
                listOf("hasCapacityFor"),
                "suspend fun UploadSessionService\\.",
            ),
            Triple(
                "src/main/kotlin/com/maodouchat/server/service/UploadSessionProgress.kt",
                listOf("updateUploadProgress", "markUploaded", "removeUncommitted"),
                "suspend fun UploadSessionService\\.",
            ),
            Triple(
                "src/main/kotlin/com/maodouchat/server/service/UploadSessionCreation.kt",
                listOf("createReplacingPending", "createUploadSession"),
                "suspend fun UploadSessionService\\.",
            ),
        )

        var totalSuspended = 0
        targets.forEach { (relative, functions, prefixPattern) ->
            val source = locate(relative).readText()
            val missingSuspend = functions.filterNot { name ->
                Regex("""$prefixPattern$name\(""").containsMatchIn(source)
            }
            assertEquals(emptyList(), missingSuspend, "$relative 这些入口必须是 suspend fun：$missingSuspend")
            assertEquals(
                0,
                BLOCKING_TRANSACTION.findAll(source).count(),
                "$relative 不得再有阻塞的同步事务",
            )
            val suspendedCount = SUSPENDED_IO_TRANSACTION.findAll(source).count()
            assertEquals(
                functions.size,
                suspendedCount,
                "$relative 的 ${functions.size} 个入口应各自使用 serverTransaction {",
            )
            totalSuspended += suspendedCount
        }
        assertEquals(12, totalSuspended, "加密附件簇应共含 12 个 serverTransaction { 入口")
    }

    @Test
    fun `upload session creation uses suspend serialization retry`() {
        val source = locate("src/main/kotlin/com/maodouchat/server/service/UploadSessionCreation.kt").readText()
        assertEquals(
            0,
            BLOCKING_RETRY.findAll(source).count(),
            "UploadSessionCreation.kt 不得再使用阻塞版 withSerializationRetry {",
        )
        assertEquals(
            2,
            SUSPENDED_RETRY.findAll(source).count(),
            "UploadSessionCreation.kt 的两个创建入口应使用 withSerializationRetrySuspend {",
        )
    }

    @Test
    fun `attachment repository facade and callers remain suspend`() {
        val repo = locate("src/main/kotlin/com/maodouchat/server/repository/EncryptedAttachmentRepository.kt").readText()
        val repoEntries = listOf(
            "hasCapacityFor",
            "createReplacingPending",
            "createUploadSession",
            "updateUploadProgress",
            "markUploaded",
            "removeUncommitted",
            "get",
            "allIds",
            "isBoundToLiveMessage",
            "deleteExpired",
            "deleteForMessage",
            "deleteForUploader",
        )
        val missingRepoSuspend = repoEntries.filterNot { name ->
            Regex("""suspend fun $name\(""").containsMatchIn(repo)
        }
        assertEquals(emptyList(), missingRepoSuspend, "EncryptedAttachmentRepository 这些入口必须是 suspend fun：$missingRepoSuspend")

        val mediaRef = locate("src/main/kotlin/com/maodouchat/server/service/MediaReferenceService.kt").readText()
        assertTrue(
            mediaRef.contains("suspend fun allReferencedAttachmentIds("),
            "MediaReferenceService.allReferencedAttachmentIds 必须保持 suspend。",
        )

        val orphanGc = locate("src/main/kotlin/com/maodouchat/server/service/OrphanGcJob.kt").readText()
        assertTrue(
            orphanGc.contains("suspend fun run("),
            "OrphanGcJob.run 必须保持 suspend。",
        )

        val shared = locate("src/main/kotlin/com/maodouchat/server/plugins/attachment/AttachmentShared.kt").readText()
        assertTrue(
            shared.contains("internal suspend fun EncryptedAttachmentRepository.removeUncommittedAndDeleteBlob("),
            "AttachmentShared.removeUncommittedAndDeleteBlob 必须保持 suspend。",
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
        val SUSPENDED_IO_TRANSACTION = Regex("""\bserverTransaction\s*\{""")
        val BLOCKING_RETRY = Regex("""\bwithSerializationRetry\s*\{""")
        val SUSPENDED_RETRY = Regex("""\bwithSerializationRetrySuspend\s*\{""")
    }
}
