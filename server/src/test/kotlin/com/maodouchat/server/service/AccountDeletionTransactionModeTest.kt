package com.maodouchat.server.service

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class AccountDeletionTransactionModeTest {

    @Test
    fun `round 14 account deletion cluster uses suspend serverTransaction without blocking transactions`() {
        val targets = listOf(
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/service/AccountDeletionOrchestrator.kt",
                signatures = listOf(
                    "suspend fun run(",
                    "suspend fun runDue(",
                    "private suspend fun scheduleRetry(",
                ),
                expectedServerTransactions = 6,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/service/AccountLifecycleService.kt",
                signatures = listOf(
                    "suspend fun deleteAccount(",
                    "suspend fun adminDeactivateAccount(",
                    "private suspend fun deactivateAccount(",
                ),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/GroupMediaReferenceRepository.kt",
                signatures = listOf(
                    "suspend fun avatarUrlsForParticipant(",
                    "suspend fun isAvatarUrlReferenced(",
                    "suspend fun allReferencedAvatarFilenames(",
                ),
                expectedServerTransactions = 3,
            ),
        )

        var totalSuspended = 0
        targets.forEach { target ->
            val source = locate(target.relative).readText()
            target.signatures.forEach { signature ->
                assertTrue(
                    source.contains(signature),
                    "${target.relative} missing signature: $signature",
                )
            }
            assertEquals(
                0,
                BLOCKING_TRANSACTION.findAll(source).count(),
                "${target.relative} must not use blocking transaction {",
            )
            assertFalse(
                BLOCKING_SERIALIZATION_RETRY.containsMatchIn(source),
                "${target.relative} must not use blocking withSerializationRetry",
            )
            val suspendedCount = SUSPENDED_IO_TRANSACTION.findAll(source).count()
            assertEquals(
                target.expectedServerTransactions,
                suspendedCount,
                "${target.relative} serverTransaction { count mismatch",
            )
            totalSuspended += suspendedCount
        }
        assertEquals(10, totalSuspended, "Round 14 cluster must contain 10 serverTransaction { blocks")
    }

    @Test
    fun `orchestrator uses NonCancellable release and Dispatchers IO for blocking cleanup`() {
        val source = locate("src/main/kotlin/com/maodouchat/server/service/AccountDeletionOrchestrator.kt").readText()
        assertTrue(source.contains("withContext(NonCancellable)"), "cancellation claim release must be NonCancellable")
        assertEquals(
            6,
            Regex("""withContext\(Dispatchers\.IO\)""").findAll(source).count(),
            "all six blocking disk cleanup steps must run on Dispatchers.IO",
        )
        assertTrue(
            Regex(
                """step\("storyImages"\)\s*\{\s*withContext\(Dispatchers\.IO\)\s*\{\s*FileStorageService\.deleteStoryImagesForUser\(userId\)""",
                RegexOption.DOT_MATCHES_ALL,
            ).containsMatchIn(source),
            "story image cleanup must stay inside the storyImages step on Dispatchers.IO",
        )
        assertTrue(
            source.contains("fun recordAccountDeletionCleanupInTx("),
            "recordAccountDeletionCleanupInTx must remain a non-suspend InTx helper",
        )
        assertFalse(source.contains("suspend fun recordAccountDeletionCleanupInTx("))
    }

    @Test
    fun `lifecycle retry, facades, and InTx helpers preserve expected coroutine boundaries`() {
        val lifecycle = locate("src/main/kotlin/com/maodouchat/server/service/AccountLifecycleService.kt").readText()
        assertEquals(
            1,
            SUSPENDED_SERIALIZATION_RETRY.findAll(lifecycle).count(),
            "AccountLifecycleService must use withSerializationRetrySuspend",
        )
        assertTrue(
            lifecycle.contains("avatarUrlsForParticipantInTx("),
            "AccountLifecycleService must call avatarUrlsForParticipantInTx inside serverTransaction",
        )

        val userLifecycle = locate("src/main/kotlin/com/maodouchat/server/repository/UserRepositoryLifecycle.kt").readText()
        assertTrue(userLifecycle.contains("suspend fun UserRepository.deleteAccount("))
        assertTrue(userLifecycle.contains("suspend fun UserRepository.adminDeactivateAccount("))

        val mediaRefRepo = locate("src/main/kotlin/com/maodouchat/server/repository/GroupMediaReferenceRepository.kt").readText()
        assertTrue(mediaRefRepo.contains("internal fun avatarUrlsForParticipantInTx("))
        assertFalse(mediaRefRepo.contains("suspend fun avatarUrlsForParticipantInTx("))

        val mediaRefService = locate("src/main/kotlin/com/maodouchat/server/service/MediaReferenceService.kt").readText()
        assertTrue(mediaRefService.contains("suspend fun allReferencedAttachmentIds("))
        assertTrue(mediaRefService.contains("suspend fun allReferencedGroupAvatarFilenames("))

        listOf(
            "src/main/kotlin/com/maodouchat/server/service/AccountContentCleanup.kt",
            "src/main/kotlin/com/maodouchat/server/service/AccountOwnedBotsCleanup.kt",
            "src/main/kotlin/com/maodouchat/server/service/AccountChatsCleanup.kt",
        ).forEach { relative ->
            val helper = locate(relative).readText()
            assertEquals(
                0,
                BLOCKING_TRANSACTION.findAll(helper).count(),
                "$relative must not open blocking transactions",
            )
            assertFalse(
                Regex("""suspend\s+fun\s+""").containsMatchIn(helper),
                "$relative InTx helpers must stay non-suspend",
            )
        }
    }

    private data class TargetSpec(
        val relative: String,
        val signatures: List<String>,
        val expectedServerTransactions: Int,
    )

    private fun locate(relative: String): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            File(dir, relative).takeIf { file -> file.isFile }?.let { file -> return file }
            File(dir, "server/$relative").takeIf { file -> file.isFile }?.let { file -> return file }
            dir = dir.parentFile
        }
        fail("Source file not found: $relative (user.dir=${System.getProperty("user.dir")})")
    }

    private companion object {
        val BLOCKING_TRANSACTION = Regex("""(?<![A-Za-z0-9_])transaction\s*(?:\([^)]*\))?\s*\{""")
        val BLOCKING_SERIALIZATION_RETRY = Regex("""\bwithSerializationRetry\s*(?:\([^)]*\))?\s*\{""")
        val SUSPENDED_SERIALIZATION_RETRY = Regex("""\bwithSerializationRetrySuspend\s*(?:\([^)]*\))?\s*\{""")
        val SUSPENDED_IO_TRANSACTION = Regex("""\bserverTransaction\s*\{""")
    }
}
