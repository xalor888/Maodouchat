package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class GroupChainPkTransactionModeTest {

    @Test
    fun `group chain and pk cluster uses suspend serverTransaction without blocking transactions`() {
        val targets = listOf(
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/GroupChainLifecycle.kt",
                receiver = "GroupChainRepository",
                entries = listOf("createChain", "joinChain"),
                expectedServerTransactions = 2,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/GroupChainQueries.kt",
                receiver = "GroupChainRepository",
                entries = listOf("listChains", "getChain"),
                expectedServerTransactions = 2,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/GroupPkLifecycle.kt",
                receiver = "GroupPkRepository",
                entries = listOf("createPk", "votePk", "closePk"),
                expectedServerTransactions = 3,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/GroupPkQueries.kt",
                receiver = "GroupPkRepository",
                entries = listOf("listChatPks", "getPk"),
                expectedServerTransactions = 2,
            ),
        )

        var totalSuspended = 0
        targets.forEach { target ->
            val source = locate(target.relative).readText()
            target.entries.forEach { entry ->
                assertTrue(
                    Regex("""suspend\s+fun\s+${target.receiver}\.$entry\(""").containsMatchIn(source),
                    "${target.relative} missing suspend entry: $entry",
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
        assertEquals(9, totalSuspended, "GroupChain/GroupPk cluster must contain 9 serverTransaction blocks")
    }

    @Test
    fun `delegates and helpers preserve suspend boundaries without nesting transactions`() {
        val delegates = locate("src/main/kotlin/com/maodouchat/server/repository/GroupChainPkDelegates.kt").readText()
        listOf(
            "createChain",
            "listChains",
            "getChain",
            "joinChain",
            "createPk",
            "listChatPks",
            "getPk",
            "votePk",
            "closePk",
        ).forEach { entry ->
            assertTrue(
                Regex("""suspend\s+fun\s+GroupCheckinRepository\.$entry\(""").containsMatchIn(delegates),
                "GroupChainPkDelegates.kt missing suspend delegate: $entry",
            )
        }
        assertEquals(0, BLOCKING_TRANSACTION.findAll(delegates).count())
        assertEquals(0, SUSPENDED_IO_TRANSACTION.findAll(delegates).count())

        listOf(
            "src/main/kotlin/com/maodouchat/server/repository/GroupChainShared.kt",
            "src/main/kotlin/com/maodouchat/server/repository/GroupPkShared.kt",
        ).forEach { relative ->
            val source = locate(relative).readText()
            assertEquals(0, BLOCKING_TRANSACTION.findAll(source).count(), "$relative must not open blocking transactions")
            assertEquals(0, SUSPENDED_IO_TRANSACTION.findAll(source).count(), "$relative must not nest serverTransaction")
        }

        val chainLifecycle = locate("src/main/kotlin/com/maodouchat/server/repository/GroupChainLifecycle.kt").readText()
        assertTrue(chainLifecycle.contains("private fun GroupChainRepository.getChainInTransaction("))
        assertFalse(chainLifecycle.contains("suspend fun GroupChainRepository.getChainInTransaction("))

        val pkLifecycle = locate("src/main/kotlin/com/maodouchat/server/repository/GroupPkLifecycle.kt").readText()
        assertTrue(pkLifecycle.contains("private fun GroupPkRepository.getPkInTransaction("))
        assertFalse(pkLifecycle.contains("suspend fun GroupPkRepository.getPkInTransaction("))
        assertTrue(pkLifecycle.contains("private suspend fun GroupPkRepository.votePkInTransaction("))
    }

    @Test
    fun `lock ordering and unique violation retry stay outside transaction boundaries`() {
        val chainLifecycle = locate("src/main/kotlin/com/maodouchat/server/repository/GroupChainLifecycle.kt").readText()
        val joinBlock = chainLifecycle.substringAfter("suspend fun GroupChainRepository.joinChain(")
        val chainChatLock = joinBlock.indexOf("Chats.selectAll().where { Chats.id eq chatId }.forUpdate()")
        val chainRowLock = joinBlock.indexOf("GroupChains.selectAll().where { GroupChains.id eq chainId }.forUpdate()")
        assertTrue(chainChatLock in 0 until chainRowLock, "joinChain must lock Chats before GroupChains")

        val pkLifecycle = locate("src/main/kotlin/com/maodouchat/server/repository/GroupPkLifecycle.kt").readText()
        val voteFn = pkLifecycle.substringAfter("suspend fun GroupPkRepository.votePk(")
            .substringBefore("private suspend fun GroupPkRepository.votePkInTransaction(")
        assertTrue(voteFn.contains("isUniqueViolation(error)"), "votePk must catch unique violations outside serverTransaction")
        assertEquals(0, SUSPENDED_IO_TRANSACTION.findAll(voteFn).count(), "votePk retry wrapper must not open serverTransaction")

        val voteTx = pkLifecycle.substringAfter("private suspend fun GroupPkRepository.votePkInTransaction(")
            .substringBefore("suspend fun GroupPkRepository.closePk(")
        val voteChatLock = voteTx.indexOf("Chats.selectAll().where { Chats.id eq chatId }.forUpdate()")
        val votePkLock = voteTx.indexOf("GroupPkRounds.selectAll().where { GroupPkRounds.id eq pkId }.forUpdate()")
        assertTrue(voteChatLock in 0 until votePkLock, "votePkInTransaction must lock Chats before GroupPkRounds")

        val closeTx = pkLifecycle.substringAfter("suspend fun GroupPkRepository.closePk(")
            .substringBefore("private fun GroupPkRepository.getPkInTransaction(")
        val closeChatLock = closeTx.indexOf("Chats.selectAll().where { Chats.id eq chatId }.forUpdate()")
        val closePkLock = closeTx.indexOf("GroupPkRounds.selectAll().where { GroupPkRounds.id eq pkId }.forUpdate()")
        assertTrue(closeChatLock in 0 until closePkLock, "closePk must lock Chats before GroupPkRounds")
    }

    @Test
    fun `group chain and pk routes do not open blocking transactions`() {
        listOf(
            "src/main/kotlin/com/maodouchat/server/plugins/poll/PollChainCoreRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/poll/PollChainChatsRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/poll/PollPkCoreRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/poll/PollPkChatsRoutes.kt",
        ).forEach { relative ->
            val source = locate(relative).readText()
            assertEquals(
                0,
                BLOCKING_TRANSACTION.findAll(source).count(),
                "$relative must not open blocking transactions",
            )
        }
    }

    private data class TargetSpec(
        val relative: String,
        val receiver: String,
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
