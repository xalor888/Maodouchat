package com.maodouchat.server.service

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class GroupInvitationTransactionModeTest {

    @Test
    fun `every group invitation repository and service entry uses suspend serverTransaction`() {
        val targets = listOf(
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/GroupInvitationIssuing.kt",
                prefixPattern = "suspend fun GroupInvitationRepository\\.",
                functions = listOf("inviteMembers", "cancel"),
                expectedServerTransactions = 2,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/GroupInvitationQueries.kt",
                prefixPattern = "suspend fun GroupInvitationRepository\\.",
                functions = listOf("listIncoming", "listForChat", "get"),
                expectedServerTransactions = 3,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/GroupInvitationResponding.kt",
                prefixPattern = "suspend fun GroupInvitationRepository\\.",
                functions = listOf("accept", "decline"),
                expectedServerTransactions = 2,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/GroupInvitationTokenConsumption.kt",
                prefixPattern = "suspend fun GroupInvitationRepository\\.",
                functions = listOf("consumeToken"),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/GroupInvitationTokenIssuing.kt",
                prefixPattern = "suspend fun GroupInvitationRepository\\.",
                functions = listOf("configureToken"),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/GroupInvitationTokenRevocation.kt",
                prefixPattern = "suspend fun GroupInvitationRepository\\.",
                functions = listOf("revokeToken", "adminRevokeTokens"),
                expectedServerTransactions = 2,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/service/GroupInvitationService.kt",
                prefixPattern = "suspend fun ",
                functions = listOf(
                    "inviteMembers",
                    "cancel",
                    "accept",
                    "decline",
                    "listIncoming",
                    "listForChat",
                    "get",
                    "configureToken",
                    "revokeToken",
                    "consumeToken",
                    "adminRevokeTokens",
                ),
                expectedServerTransactions = 0,
            ),
        )

        var totalSuspended = 0
        targets.forEach { target ->
            val source = locate(target.relative).readText()
            val missingSuspend = target.functions.filterNot { name ->
                Regex("""${target.prefixPattern}$name\(""").containsMatchIn(source)
            }
            assertEquals(emptyList(), missingSuspend, "${target.relative} missing suspend fun: $missingSuspend")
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
        assertEquals(11, totalSuspended, "GroupInvitation cluster must have 11 serverTransaction { blocks")

        val repositoryBaseSource =
            locate("src/main/kotlin/com/maodouchat/server/repository/GroupInvitationRepository.kt").readText()
        assertEquals(0, BLOCKING_TRANSACTION.findAll(repositoryBaseSource).count())
    }

    @Test
    fun `accept uses suspended serialization retry and group creation avoids nested invite transaction`() {
        val respondingSource =
            locate("src/main/kotlin/com/maodouchat/server/repository/GroupInvitationResponding.kt").readText()
        assertTrue(respondingSource.contains("withSerializationRetrySuspend {"))
        assertFalse(BLOCKING_SERIALIZATION_RETRY.containsMatchIn(respondingSource))

        val issuingSource =
            locate("src/main/kotlin/com/maodouchat/server/repository/GroupInvitationIssuing.kt").readText()
        assertTrue(issuingSource.contains("internal fun GroupInvitationRepository.inviteMembersInTx("))

        val serviceSource =
            locate("src/main/kotlin/com/maodouchat/server/service/GroupInvitationService.kt").readText()
        assertTrue(serviceSource.contains("internal fun inviteMembersInTx("))

        val creationTypesSource =
            locate("src/main/kotlin/com/maodouchat/server/service/ConversationCreationTypes.kt").readText()
        assertTrue(creationTypesSource.contains("invitationService.inviteMembersInTx("))
        assertFalse(creationTypesSource.contains("invitationService.inviteMembers("))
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
            ?: fail("Source file not found: $relative (checked ${candidates.map { candidate -> candidate.absolutePath }})")
    }

    private companion object {
        val BLOCKING_TRANSACTION = Regex("""(?<![A-Za-z0-9_])transaction\s*(?:\([^)]*\))?\s*\{""")
        val BLOCKING_SERIALIZATION_RETRY = Regex("""\bwithSerializationRetry\s*(?:\([^)]*\))?\s*\{""")
        val SUSPENDED_IO_TRANSACTION = Regex("""\bserverTransaction\s*\{""")
    }
}

