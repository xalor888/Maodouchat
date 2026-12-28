package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class SenderKeyAndSnapshotTransactionModeTest {

    @Test
    fun `sender key repository and snapshot store use suspend serverTransaction and share visibility helper`() {
        val targets = listOf(
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/SenderKeyDistributionRepository.kt",
                entries = listOf(
                    """suspend\s+fun\s+blockedPeerIds\(""",
                    """suspend\s+fun\s+getStatus\(""",
                ),
                expectedServerTransactions = 2,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/messaging/v2/ConversationDeviceSnapshotStore.kt",
                entries = listOf(
                    """suspend\s+fun\s+resolveAuthenticatedDevice\(""",
                    """suspend\s+fun\s+conversationSnapshot\(""",
                ),
                expectedServerTransactions = 2,
            ),
        )

        targets.forEach { target ->
            val source = locate(target.relative).readText()
            target.entries.forEach { pattern ->
                assertTrue(
                    Regex(pattern).containsMatchIn(source),
                    "${target.relative} missing suspend entry matching: $pattern",
                )
            }
            assertEquals(
                0,
                BLOCKING_TRANSACTION.findAll(source).count(),
                "${target.relative} must not use blocking transaction",
            )
            assertFalse(
                BLOCKING_SERIALIZATION_RETRY.containsMatchIn(source),
                "${target.relative} must not use blocking withSerializationRetry",
            )
            assertFalse(
                RETURN_AT_TRANSACTION.containsMatchIn(source),
                "${target.relative} must not contain return@transaction",
            )
            assertEquals(
                target.expectedServerTransactions,
                SUSPENDED_IO_TRANSACTION.findAll(source).count(),
                "${target.relative} serverTransaction count mismatch",
            )
            assertTrue(
                source.contains("ConversationVisibility.blockedPeerIdsInTx("),
                "${target.relative} must reuse ConversationVisibility.blockedPeerIdsInTx",
            )
        }

        val senderKeyRepo = locate("src/main/kotlin/com/maodouchat/server/repository/SenderKeyDistributionRepository.kt").readText()
        assertFalse(senderKeyRepo.contains("ConversationDeviceSnapshotStore"))
        assertTrue(senderKeyRepo.contains("private fun senderKeyMessageFilter("))

        val snapshotStore = locate("src/main/kotlin/com/maodouchat/server/messaging/v2/ConversationDeviceSnapshotStore.kt").readText()
        assertFalse(snapshotStore.contains("BlockedUsers"))
        assertTrue(snapshotStore.contains("confirmedEncryptableDeviceTargets(deliverableParticipantIds)"))
        assertTrue(snapshotStore.contains("deviceDirectory.isDeviceConfirmedInTx(userId, deviceId)"))
        assertTrue(snapshotStore.contains("deviceDirectory.getConfirmedDeviceTargetsInTx(ids)"))
    }

    @Test
    fun `facade and route callers use suspend APIs without redundant IO wrappers`() {
        val v2Repo = locate("src/main/kotlin/com/maodouchat/server/messaging/v2/MessagingV2Repository.kt").readText()
        assertTrue(Regex("""suspend\s+fun\s+resolveAuthenticatedDevice\(""").containsMatchIn(v2Repo))
        assertTrue(Regex("""suspend\s+fun\s+conversationSnapshot\(""").containsMatchIn(v2Repo))

        val callPrincipal = locate("src/main/kotlin/com/maodouchat/server/plugins/CallPrincipal.kt").readText()
        assertTrue(Regex("""suspend\s+fun\s+ApplicationCall\.deviceSessionBinding\(""").containsMatchIn(callPrincipal))

        listOf(
            "src/main/kotlin/com/maodouchat/server/plugins/MessagingV2SnapshotRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/UserSyncRoutes.kt",
        ).forEach { relative ->
            val source = locate(relative).readText()
            assertFalse(source.contains("withContext(Dispatchers.IO)"), "$relative should not wrap suspend calls in Dispatchers.IO")
            assertFalse(source.contains("import kotlinx.coroutines.Dispatchers"), "$relative has unused Dispatchers import")
            assertEquals(0, BLOCKING_TRANSACTION.findAll(source).count())
        }

        listOf(
            "src/main/kotlin/com/maodouchat/server/plugins/MessagingV2InboxRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/MessagingV2SendRoutes.kt",
        ).forEach { relative ->
            val source = locate(relative).readText()
            assertFalse(
                Regex("""withContext\(Dispatchers\.IO\)\s*\{\s*call\.deviceSessionBinding\(""").containsMatchIn(source),
                "$relative should call suspend deviceSessionBinding directly",
            )
            assertEquals(0, BLOCKING_TRANSACTION.findAll(source).count())
        }

        val auditLogRoutes = locate("src/main/kotlin/com/maodouchat/server/plugins/group/GroupAdminAuditLogRoutes.kt").readText()
        assertFalse(auditLogRoutes.contains("signalKeyRepoForAuthDevice"))
        assertTrue(auditLogRoutes.contains("call.authDeviceId(signalKeyRepository)"))
        assertTrue(auditLogRoutes.contains("getConfirmedDeviceTargets(deliverableParticipantIds)"))
        assertEquals(0, BLOCKING_TRANSACTION.findAll(auditLogRoutes).count())
    }

    private data class TargetSpec(
        val relative: String,
        val entries: List<String>,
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
        val SUSPENDED_IO_TRANSACTION = Regex("""\bserverTransaction\s*\{""")
        val RETURN_AT_TRANSACTION = Regex("""return@transaction\b""")
    }
}
