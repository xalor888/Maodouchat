package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class ChatTopicRepositoryTransactionModeTest {

    @Test
    fun `chat topic repository cluster uses suspend serverTransaction without blocking transactions`() {
        val targets = listOf(
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/ChatTopicRepository.kt",
                entries = listOf(
                    """suspend\s+fun\s+listTopics\(""",
                    """suspend\s+fun\s+createTopic\(""",
                    """suspend\s+fun\s+updateTopic\(""",
                    """suspend\s+fun\s+deleteTopic\(""",
                    """suspend\s+fun\s+assignMessage\(""",
                    """suspend\s+fun\s+updateTopicReadState\(""",
                    """suspend\s+fun\s+markAllTopicsRead\(""",
                ),
                expectedServerTransactions = 0,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/ChatTopicQueries.kt",
                entries = listOf("""internal\s+suspend\s+fun\s+ChatTopicRepository\.listTopicsImpl\("""),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/ChatTopicLifecycle.kt",
                entries = listOf(
                    """internal\s+suspend\s+fun\s+ChatTopicRepository\.createTopicImpl\(""",
                    """internal\s+suspend\s+fun\s+ChatTopicRepository\.updateTopicImpl\(""",
                    """internal\s+suspend\s+fun\s+ChatTopicRepository\.deleteTopicImpl\(""",
                ),
                expectedServerTransactions = 3,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/ChatTopicAssignments.kt",
                entries = listOf(
                    """internal\s+suspend\s+fun\s+ChatTopicRepository\.assignMessageImpl\(""",
                    """private\s+suspend\s+fun\s+ChatTopicRepository\.assignMessageInTx\(""",
                ),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/ChatTopicReadStates.kt",
                entries = listOf(
                    """internal\s+suspend\s+fun\s+ChatTopicRepository\.updateTopicReadStateImpl\(""",
                    """private\s+suspend\s+fun\s+ChatTopicRepository\.updateTopicReadStateInTx\(""",
                    """internal\s+suspend\s+fun\s+ChatTopicRepository\.markAllTopicsReadImpl\(""",
                ),
                expectedServerTransactions = 2,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/ChatTopicRepositorySupport.kt",
                entries = listOf(
                    """internal\s+fun\s+resolveTopicGroupAccessInTx\(""",
                    """internal\s+fun\s+loadMessageMetadataByIdsInTx\(""",
                ),
                expectedServerTransactions = 0,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/ChatTopicRepositoryModels.kt",
                entries = listOf("""sealed\s+interface\s+ChatTopicError\b"""),
                expectedServerTransactions = 0,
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
        assertEquals(7, totalSuspended, "ChatTopicRepository cluster must contain 7 serverTransaction blocks")
    }

    @Test
    fun `in-tx helpers remain non-suspend and lock order stays Chats before ChatTopics`() {
        val facade = locate("src/main/kotlin/com/maodouchat/server/repository/ChatTopicRepository.kt").readText()
        listOf(
            "advanceReadStateForOwnMessageInTx",
            "findAssignedTopicIdInTx",
            "lockTopicForSendInTx",
            "hasTopicAssignmentCapacityInTx",
            "assignNewMessageToTopicInTx",
        ).forEach { helper ->
            assertTrue(facade.contains("internal fun $helper("), "Missing non-suspend helper: $helper")
            assertFalse(facade.contains("suspend fun $helper("), "In-tx helper must not be suspend: $helper")
        }

        val queries = locate("src/main/kotlin/com/maodouchat/server/repository/ChatTopicQueries.kt").readText()
        assertTrue(queries.contains("lockChat = false"), "listTopicsImpl must not lock chat row")

        val lifecycle = locate("src/main/kotlin/com/maodouchat/server/repository/ChatTopicLifecycle.kt").readText()
        val createFn = lifecycle.substringAfter("internal suspend fun ChatTopicRepository.createTopicImpl(")
            .substringBefore("internal suspend fun ChatTopicRepository.updateTopicImpl(")
        assertTrue(createFn.contains("isUniqueViolation(conflict)"), "createTopicImpl must handle unique violations")
        assertTrue(createFn.contains("lockChat = true"), "createTopicImpl must lock chat row")

        val updateFn = lifecycle.substringAfter("internal suspend fun ChatTopicRepository.updateTopicImpl(")
            .substringBefore("internal suspend fun ChatTopicRepository.deleteTopicImpl(")
        assertTrue(updateFn.contains("isUniqueViolation(conflict)"), "updateTopicImpl must handle unique violations")
        assertLockOrder(updateFn, "lockChat = true", ".forUpdate()", "updateTopicImpl")

        val deleteFn = lifecycle.substringAfter("internal suspend fun ChatTopicRepository.deleteTopicImpl(")
        assertTrue(deleteFn.contains("lockChat = true"), "deleteTopicImpl must lock chat row")
        val readStateDelete = deleteFn.indexOf("ChatTopicReadStates.deleteWhere")
        val assignmentDelete = deleteFn.indexOf("ChatTopicMessages.deleteWhere")
        val topicDelete = deleteFn.indexOf("ChatTopics.deleteWhere")
        assertTrue(
            readStateDelete in 0 until assignmentDelete && assignmentDelete < topicDelete,
            "deleteTopicImpl must delete read states, then assignments, then topic",
        )

        val assignments = locate("src/main/kotlin/com/maodouchat/server/repository/ChatTopicAssignments.kt").readText()
        val assignRetry = assignments.substringAfter("internal suspend fun ChatTopicRepository.assignMessageImpl(")
            .substringBefore("private suspend fun ChatTopicRepository.assignMessageInTx(")
        assertTrue(assignRetry.contains("isUniqueViolation(conflict)"))
        assertEquals(0, SUSPENDED_IO_TRANSACTION.findAll(assignRetry).count())
        assertTrue(assignments.contains("lockChat = true"), "assignMessageInTx must lock chat row")

        val readStates = locate("src/main/kotlin/com/maodouchat/server/repository/ChatTopicReadStates.kt").readText()
        val readStateRetry = readStates.substringAfter("internal suspend fun ChatTopicRepository.updateTopicReadStateImpl(")
            .substringBefore("private suspend fun ChatTopicRepository.updateTopicReadStateInTx(")
        assertTrue(readStateRetry.contains("isUniqueViolation(conflict)"))
        assertEquals(0, SUSPENDED_IO_TRANSACTION.findAll(readStateRetry).count())
        val readStateTx = readStates.substringAfter("private suspend fun ChatTopicRepository.updateTopicReadStateInTx(")
            .substringBefore("internal suspend fun ChatTopicRepository.markAllTopicsReadImpl(")
        assertLockOrder(readStateTx, "lockChat = true", ".forUpdate()", "updateTopicReadStateInTx")
        val markAllTx = readStates.substringAfter("internal suspend fun ChatTopicRepository.markAllTopicsReadImpl(")
            .substringBefore("internal fun advanceReadStateForOwnMessageInTxImpl(")
        assertTrue(markAllTx.contains("lockChat = true"), "markAllTopicsReadImpl must lock chat row")
    }

    @Test
    fun `chat topic routes do not open transactions directly`() {
        val routes = locate("src/main/kotlin/com/maodouchat/server/plugins/conversation/ChatTopicRoutes.kt").readText()
        assertEquals(0, BLOCKING_TRANSACTION.findAll(routes).count())
        assertEquals(0, SUSPENDED_IO_TRANSACTION.findAll(routes).count())
    }

    private fun assertLockOrder(source: String, first: String, second: String, context: String) {
        val firstIdx = source.indexOf(first)
        val secondIdx = source.indexOf(second)
        assertTrue(firstIdx in 0 until secondIdx, "$context must acquire '$first' before '$second'")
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
