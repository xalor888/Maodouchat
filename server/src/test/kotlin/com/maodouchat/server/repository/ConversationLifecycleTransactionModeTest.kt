package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class ConversationLifecycleTransactionModeTest {

    @Test
    fun `lifecycle and creation core entrypoints use suspend serverTransaction without blocking transactions`() {
        val targets = listOf(
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/ConversationLifecycleRepository.kt",
                entries = listOf(
                    """suspend\s+fun\s+leave\(""",
                ),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/ConversationCreationCore.kt",
                entries = listOf(
                    """suspend\s+fun\s+ConversationCreationRepository\.create\(""",
                    """internal\s+fun\s+ConversationCreationRepository\.createInTx\(""",
                ),
                expectedServerTransactions = 1,
            ),
        )

        var totalSuspended = 0
        targets.forEach { target ->
            val source = locate(target.relative).readText()
            target.entries.forEach { pattern ->
                assertTrue(
                    Regex(pattern).containsMatchIn(source),
                    "${target.relative} missing entry matching: $pattern",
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
            val suspendedCount = SUSPENDED_IO_TRANSACTION.findAll(source).count()
            assertEquals(
                target.expectedServerTransactions,
                suspendedCount,
                "${target.relative} serverTransaction count mismatch",
            )
            totalSuspended += suspendedCount
        }
        assertEquals(2, totalSuspended, "Conversation lifecycle/creation core cluster must contain 2 serverTransaction blocks")
    }

    @Test
    fun `lock ordering audit sync and deletion semantics stay preserved`() {
        val lifecycle = locate("src/main/kotlin/com/maodouchat/server/repository/ConversationLifecycleRepository.kt").readText()
        val leaveBlock = lifecycle.substringAfter("suspend fun leave(")
        assertOrder(
            leaveBlock,
            "BotRepository.isBotDeliverableInTx(userId, System.currentTimeMillis())",
            "Chats.selectAll().where { Chats.id eq chatId }.forUpdate()",
            "ChatParticipants.selectAll()",
            "chat[Chats.chatType] == ChatType.CHANNEL && current[ChatParticipants.role] == ROLE_OWNER",
            """GroupMutationTransaction.insertAudit(chatId, userId, "MEMBER_LEFT", subscriberId)""",
            "Chats.update({ Chats.id eq chatId })",
            "ChatUserSettings.deleteWhere",
            "ConversationStateDeletion.deleteConversation(chatId)",
            "LeaveConversationResult.OWNER_TRANSFER_REQUIRED",
            "ChatUserSettings.deleteWhere",
            "ConversationStateDeletion.deleteParticipantState(chatId, userId)",
            "ChatParticipants.deleteWhere",
            "ConversationStateDeletion.deleteConversation(chatId)",
            "DirectChatPairs.deleteWhere",
            "SecretChatPairs.deleteWhere",
            "Chats.update({ Chats.id eq chatId })",
            """GroupMutationTransaction.insertAudit(chatId, userId, "MEMBER_LEFT", userId)""",
            "recordConversationSyncEventInTx(",
        )
        assertTrue(
            leaveBlock.contains("UserEventPayloadRef.MEMBERSHIP_CHANGED"),
            "group member leave must keep MEMBERSHIP_CHANGED sync event payload",
        )

        val creationCore = locate("src/main/kotlin/com/maodouchat/server/repository/ConversationCreationCore.kt").readText()
        val createBlock = creationCore.substringAfter("suspend fun ConversationCreationRepository.create(")
            .substringBefore("internal fun ConversationCreationRepository.createInTx(")
        assertTrue(
            createBlock.contains("serverTransaction {") && createBlock.contains("createInTx("),
            "create must delegate to createInTx inside serverTransaction",
        )
        val createInTxBlock = creationCore.substringAfter("internal fun ConversationCreationRepository.createInTx(")
        assertOrder(
            createInTxBlock,
            "validateParticipantsInTx(uniqueParticipantIds).throwIfInvalid()",
            "Chats.insert",
            "ChatParticipants.batchInsert(uniqueParticipantIds)",
            "recordConversationSyncEventInTx(",
        )
        assertTrue(
            createInTxBlock.contains("UserEventPayloadRef.CREATED"),
            "createInTx must keep CREATED sync event payload",
        )
    }

    @Test
    fun `command facade and leave callers use suspend signatures without blocking transactions`() {
        val commandService = locate("src/main/kotlin/com/maodouchat/server/service/ConversationCommandService.kt").readText()
        assertTrue(
            Regex("""suspend\s+fun\s+leave\(""").containsMatchIn(commandService),
            "ConversationCommandService.leave must be suspend",
        )
        listOf(
            "src/main/kotlin/com/maodouchat/server/service/ConversationCommandService.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/conversation/ConversationLeaveRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/bot/table/BotJsonActionTable.kt",
            "src/main/kotlin/com/maodouchat/server/service/ConversationCreationService.kt",
            "src/main/kotlin/com/maodouchat/server/service/ConversationCreationTypes.kt",
        ).forEach { relative ->
            val source = locate(relative).readText()
            assertEquals(
                0,
                BLOCKING_TRANSACTION.findAll(source).count(),
                "$relative must not open blocking transactions",
            )
        }
    }

    private fun assertOrder(source: String, vararg tokens: String) {
        var previous = -1
        tokens.forEach { token ->
            val index = source.indexOf(token, startIndex = if (previous < 0) 0 else previous + 1)
            assertTrue(index > previous, "Expected '$token' after index $previous in block")
            previous = index
        }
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
