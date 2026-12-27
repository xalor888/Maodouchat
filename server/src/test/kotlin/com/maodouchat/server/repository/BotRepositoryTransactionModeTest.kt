package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class BotRepositoryTransactionModeTest {

    @Test
    fun `every round 13 bot repository file uses suspend serverTransaction`() {
        val targets = listOf(
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/BotChatCommands.kt",
                prefixPattern = "suspend fun BotRepository\\.",
                functions = listOf("listEnabledBotsInChat", "listCommandsForChat", "findEnabledBotByUsername"),
                expectedServerTransactions = 3,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/BotCommandQueueing.kt",
                prefixPattern = "suspend fun BotRepository\\.",
                functions = listOf("enqueueCallbackIfAuthorized", "enqueueUserCommand"),
                expectedServerTransactions = 2,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/BotCreation.kt",
                prefixPattern = "suspend fun BotRepository\\.",
                functions = listOf("create"),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/BotDeliverabilityChecks.kt",
                prefixPattern = "suspend fun BotRepository\\.",
                functions = listOf("isBotDeliverable"),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/BotInbox.kt",
                prefixPattern = "suspend fun BotRepository\\.",
                functions = listOf("countPendingUpdates", "enqueueUpdate", "getUpdates", "deleteUpdates"),
                expectedServerTransactions = 4,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/BotLifecycleAdminQueries.kt",
                prefixPattern = "suspend fun BotRepository\\.",
                functions = listOf("groupChatIdsFor", "setAdminEnabled", "adminList"),
                expectedServerTransactions = 3,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/BotRepository.kt",
                prefixPattern = "suspend fun ",
                functions = listOf("purgeOldInbox", "purgeOldCommandLogs", "purgeOldWebhookOutbox"),
                expectedServerTransactions = 3,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/BotTokenRotation.kt",
                prefixPattern = "suspend fun BotRepository\\.",
                functions = listOf("regenerateToken"),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/BotWebhook.kt",
                prefixPattern = "suspend fun BotRepository\\.",
                functions = listOf("getTokenHash"),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/BotWebhookConfig.kt",
                prefixPattern = "suspend fun BotRepository\\.",
                functions = listOf("setWebhook", "setWebhookByToken", "setWebAppUrl"),
                expectedServerTransactions = 3,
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
        assertEquals(22, totalSuspended, "Round 13 BotRepository target files must have 22 serverTransaction { blocks")
    }

    @Test
    fun `entire BotRepository cluster has zero blocking transactions and keeps InTx helpers non-suspend`() {
        val repositoryDir = locate("src/main/kotlin/com/maodouchat/server/repository/BotRepository.kt").parentFile
        val botFiles = repositoryDir.listFiles { file ->
            file.isFile && file.name.startsWith("Bot") && file.name.endsWith(".kt")
        }?.sortedBy { file -> file.name } ?: fail("Could not list Bot*.kt files")

        assertTrue(botFiles.size >= 15, "Expected full BotRepository cluster files")
        botFiles.forEach { file ->
            val source = file.readText()
            assertEquals(
                0,
                BLOCKING_TRANSACTION.findAll(source).count(),
                "${file.name} must not contain blocking transaction {",
            )
            assertFalse(
                BLOCKING_SERIALIZATION_RETRY.containsMatchIn(source),
                "${file.name} must not contain blocking withSerializationRetry",
            )
        }

        val deliverabilitySource =
            locate("src/main/kotlin/com/maodouchat/server/repository/BotDeliverabilityChecks.kt").readText()
        assertTrue(deliverabilitySource.contains("internal fun BotRepository.isOwnerDeliverable("))
        assertTrue(deliverabilitySource.contains("internal fun BotRepository.isBotDeliverableInTx("))

        val inboxSource =
            locate("src/main/kotlin/com/maodouchat/server/repository/BotInbox.kt").readText()
        assertTrue(inboxSource.contains("internal fun BotRepository.countPendingUpdatesInTx("))
    }

    private data class TargetSpec(
        val relative: String,
        val prefixPattern: String,
        val functions: List<String>,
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
    }
}
