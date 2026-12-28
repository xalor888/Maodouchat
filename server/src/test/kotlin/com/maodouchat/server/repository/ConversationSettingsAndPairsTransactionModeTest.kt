package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class ConversationSettingsAndPairsTransactionModeTest {

    @Test
    fun `settings pairs guards and creation service use suspend serverTransaction without blocking transactions`() {
        val targets = listOf(
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/ConversationSettingsRepository.kt",
                entries = listOf(
                    """suspend\s+fun\s+updateUserSettings\(""",
                    """suspend\s+fun\s+setDisappearingMessages\(""",
                    """suspend\s+fun\s+areNotificationsMuted\(""",
                    """suspend\s+fun\s+mutedUserIds\(""",
                ),
                expectedServerTransactions = 4,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/ConversationDirectPairs.kt",
                entries = listOf(
                    """suspend\s+fun\s+ConversationCreationRepository\.getOrCreateDirect\(""",
                    """suspend\s+fun\s+ConversationCreationRepository\.findDirect\(""",
                    """private\s+suspend\s+fun\s+ConversationCreationRepository\.ensureDirectMapping\(""",
                ),
                expectedServerTransactions = 3,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/ConversationSecretPairs.kt",
                entries = listOf(
                    """suspend\s+fun\s+ConversationCreationRepository\.getOrCreateSecret\(""",
                    """suspend\s+fun\s+ConversationCreationRepository\.findSecret\(""",
                ),
                expectedServerTransactions = 2,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/ConversationCreationGuards.kt",
                entries = listOf(
                    """suspend\s+fun\s+ConversationCreationRepository\.validateParticipants\(""",
                ),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/service/ConversationCreationService.kt",
                entries = listOf(
                    """suspend\s+fun\s+create\(""",
                    """suspend\s+fun\s+getOrCreateDirect\(""",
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
            val suspendedCount = SUSPENDED_IO_TRANSACTION.findAll(source).count()
            assertEquals(
                target.expectedServerTransactions,
                suspendedCount,
                "${target.relative} serverTransaction count mismatch",
            )
            totalSuspended += suspendedCount
        }
        assertEquals(11, totalSuspended, "Conversation settings/pairs/creation cluster must contain 11 serverTransaction blocks")
    }

    @Test
    fun `lock ordering unique-violation retries and non-nested boundaries stay preserved`() {
        val settings = locate("src/main/kotlin/com/maodouchat/server/repository/ConversationSettingsRepository.kt").readText()
        val updateSettingsBlock = settings.substringAfter("suspend fun updateUserSettings(")
            .substringBefore("suspend fun setDisappearingMessages(")
        assertOrder(
            updateSettingsBlock,
            "Chats.select(Chats.id).where { Chats.id eq chatId }.forUpdate()",
            "isParticipantInTx(chatId, userId)",
            "ChatUserSettings.selectAll()",
            "recordConversationSyncEventInTx(",
        )

        val disappearingBlock = settings.substringAfter("suspend fun setDisappearingMessages(")
            .substringBefore("suspend fun areNotificationsMuted(")
        assertOrder(
            disappearingBlock,
            "Chats.selectAll().where { Chats.id eq chatId }.forUpdate()",
            "isParticipantInTx(chatId, actorId)",
            "Chats.update(",
            "recordConversationSyncEventInTx(",
        )

        val direct = locate("src/main/kotlin/com/maodouchat/server/repository/ConversationDirectPairs.kt").readText()
        val getOrCreateDirectBlock = direct.substringAfter("suspend fun ConversationCreationRepository.getOrCreateDirect(")
            .substringBefore("suspend fun ConversationCreationRepository.findDirect(")
        assertOrder(
            getOrCreateDirectBlock,
            "validateParticipantsInTx(",
            "lookupDirectIdInTx(",
            "ensureDirectMappingInTx(",
            "createPairedConversationInTx(",
            "isUniqueViolation(error)",
            "findDirect(userId1, userId2)",
        )
        val ensureMappingInTx = direct.substringAfter("private fun ConversationCreationRepository.ensureDirectMappingInTx(")
        assertOrder(
            ensureMappingInTx,
            "Chats.select(Chats.id).where { Chats.id eq chatId }.forUpdate()",
            "isIntactPairInTx(",
            "DirectChatPairs.insert",
        )

        val secret = locate("src/main/kotlin/com/maodouchat/server/repository/ConversationSecretPairs.kt").readText()
        val getOrCreateSecretBlock = secret.substringAfter("suspend fun ConversationCreationRepository.getOrCreateSecret(")
            .substringBefore("suspend fun ConversationCreationRepository.findSecret(")
        assertOrder(
            getOrCreateSecretBlock,
            "validateParticipantsInTx(",
            "lookupSecretIdInTx(",
            "createPairedConversationInTx(",
            "isUniqueViolation(error)",
            "findSecret(userId1, userId2)",
        )

        val creationService = locate("src/main/kotlin/com/maodouchat/server/service/ConversationCreationService.kt").readText()
        val pairedBranch = creationService.substringAfter("when (normalized.chatType)")
            .substringBefore("serverTransaction {")
        assertTrue(
            pairedBranch.contains("ChatType.DIRECT, ChatType.SECRET -> createPaired(normalized)"),
            "DIRECT/SECRET creation must run outside outer serverTransaction so unique-violation recovery uses a fresh transaction",
        )
        assertFalse(
            creationService.contains("creationRepository.validateParticipants("),
            "ConversationCreationService must call validateParticipantsInTx instead of nesting validateParticipants",
        )

        val creationTypes = locate("src/main/kotlin/com/maodouchat/server/service/ConversationCreationTypes.kt").readText()
        assertTrue(
            creationTypes.contains("internal suspend fun ConversationCreationService.createPaired("),
            "createPaired must be suspend",
        )
        assertFalse(
            creationTypes.contains("creationRepository.create("),
            "createChannel and createGroup must call createInTx instead of nesting ConversationCreationRepository.create",
        )
    }

    @Test
    fun `command facade and route callers keep suspend signatures without blocking transactions`() {
        val commandService = locate("src/main/kotlin/com/maodouchat/server/service/ConversationCommandService.kt").readText()
        listOf(
            """suspend\s+fun\s+create\(""",
            """suspend\s+fun\s+leave\(""",
            """suspend\s+fun\s+getOrCreateDirect\(""",
            """suspend\s+fun\s+updateSettings\(""",
            """suspend\s+fun\s+setDisappearingMessages\(""",
        ).forEach { pattern ->
            assertTrue(
                Regex(pattern).containsMatchIn(commandService),
                "ConversationCommandService missing suspend method matching: $pattern",
            )
        }
        listOf(
            "src/main/kotlin/com/maodouchat/server/plugins/conversation/ConversationSettingsGeneralRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/conversation/ConversationSettingsDisappearingRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/conversation/ConversationCreateRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/service/ConversationCommandService.kt",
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

    @Test
    fun `conversation lifecycle leave uses suspend serverTransaction and keeps lock order`() {
        val lifecycle = locate("src/main/kotlin/com/maodouchat/server/repository/ConversationLifecycleRepository.kt").readText()
        assertTrue(
            Regex("""suspend\s+fun\s+leave\(""").containsMatchIn(lifecycle),
            "ConversationLifecycleRepository.leave must be suspend",
        )
        assertEquals(
            0,
            BLOCKING_TRANSACTION.findAll(lifecycle).count(),
            "ConversationLifecycleRepository must not open blocking transactions",
        )
        assertEquals(
            1,
            SUSPENDED_IO_TRANSACTION.findAll(lifecycle).count(),
            "ConversationLifecycleRepository must contain one serverTransaction",
        )
        assertFalse(
            RETURN_AT_TRANSACTION.containsMatchIn(lifecycle),
            "ConversationLifecycleRepository must not contain return@transaction",
        )
        assertOrder(
            lifecycle,
            "Chats.selectAll().where { Chats.id eq chatId }.forUpdate()",
            "ChatParticipants.selectAll()",
            "ConversationStateDeletion.deleteConversation(chatId)",
        )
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
