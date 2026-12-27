package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class AnnouncementTransactionModeTest {

    @Test
    fun `announcement repository cluster uses suspend serverTransaction without blocking transactions`() {
        val targets = listOf(
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/AnnouncementQueries.kt",
                entries = listOf("get", "list", "activeForUser", "stats"),
                expectedServerTransactions = 4,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/AnnouncementDrafting.kt",
                entries = listOf("create", "update"),
                expectedServerTransactions = 2,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/AnnouncementPublishing.kt",
                entries = listOf("publish", "cancel"),
                expectedServerTransactions = 2,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/AnnouncementDeletion.kt",
                entries = listOf("delete"),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/AnnouncementAcks.kt",
                entries = listOf("ackedAnnouncementIds", "isAckVisibleToUser", "markAcked", "ackedCount"),
                expectedServerTransactions = 4,
            ),
        )

        var totalSuspended = 0
        targets.forEach { target ->
            val source = locate(target.relative).readText()
            target.entries.forEach { entry ->
                assertTrue(
                    Regex("""suspend\s+fun\s+AnnouncementRepository\.$entry\(""").containsMatchIn(source),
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
        assertEquals(13, totalSuspended, "AnnouncementRepository cluster must contain 13 serverTransaction blocks")
    }

    @Test
    fun `write paths reuse non-suspend getInTx without nesting serverTransaction`() {
        val queries = locate("src/main/kotlin/com/maodouchat/server/repository/AnnouncementQueries.kt").readText()
        assertTrue(
            queries.contains("internal fun AnnouncementRepository.getInTx("),
            "AnnouncementQueries.kt must expose non-suspend getInTx helper",
        )
        assertFalse(
            queries.contains("suspend fun AnnouncementRepository.getInTx("),
            "getInTx must remain non-suspend",
        )

        listOf(
            "src/main/kotlin/com/maodouchat/server/repository/AnnouncementDrafting.kt",
            "src/main/kotlin/com/maodouchat/server/repository/AnnouncementPublishing.kt",
        ).forEach { relative ->
            val source = locate(relative).readText()
            assertEquals(
                2,
                Regex("""\bgetInTx\(id\)""").findAll(source).count(),
                "$relative must call getInTx(id) inside its two write transactions",
            )
            assertFalse(
                Regex("""(?<![A-Za-z0-9_])get\(id\)""").containsMatchIn(source),
                "$relative must not nest suspended get(id) inside serverTransaction",
            )
        }
    }

    @Test
    fun `announcement routes do not open blocking transactions`() {
        listOf(
            "src/main/kotlin/com/maodouchat/server/plugins/announcement/AnnouncementCrudReadRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/announcement/AnnouncementCrudWriteRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/announcement/AnnouncementLifecyclePublishRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/announcement/AnnouncementLifecycleStatsRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/announcement/AnnouncementClientRoutes.kt",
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
