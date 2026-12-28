package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class Round22TransactionModeTest {

    @Test
    fun `user sync cluster files are split cleanly without blocking transactions`() {
        val targets = listOf(
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/UserSyncRepository.kt",
                entries = listOf(
                    """suspend\s+fun\s+recordEvent\(""",
                    """suspend\s+fun\s+recordEvents\(""",
                    """suspend\s+fun\s+eventsSince\(""",
                    """suspend\s+fun\s+syncPoint\(""",
                    """suspend\s+fun\s+advanceSyncPoint\(""",
                    """suspend\s+fun\s+currentPts\(""",
                    """suspend\s+fun\s+purgeEventsOlderThan\(""",
                ),
                expectedServerTransactions = 7,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/UserSyncEventWriters.kt",
                entries = listOf(
                    """fun\s+recordMessageSyncEventsInTx\(""",
                    """fun\s+recordServiceMessageSyncEventsInTx\(""",
                    """fun\s+recordConversationSyncEventInTx\(""",
                    """fun\s+recordPresenceSyncEventInTx\(""",
                    """internal\s+fun\s+batchInsertUserEventsInTx\(""",
                ),
                expectedServerTransactions = 0,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/UserSyncVisibility.kt",
                entries = listOf(
                    """internal\s+fun\s+currentUserPtsInTx\(""",
                    """internal\s+fun\s+userSyncVisibilityPredicate\(""",
                ),
                expectedServerTransactions = 0,
            ),
        )
        targets.forEach(::assertTarget)

        val commentRoutes = locate("src/main/kotlin/com/maodouchat/server/plugins/channel/ChannelPostCommentRoutes.kt").readText()
        assertTrue("findIdsByUsernames(" in commentRoutes)
        assertTrue("recordEvents(" in commentRoutes)
        assertFalse("findByUsername(" in commentRoutes)
        assertFalse("recordEvent(" in commentRoutes)
    }

    @Test
    fun `round 22 migrated repositories and services use suspend serverTransaction`() {
        val targets = listOf(
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/NotificationPreferenceRepository.kt",
                entries = listOf(
                    """suspend\s+fun\s+getSettings\(""",
                    """suspend\s+fun\s+getSettingsBatch\(""",
                    """suspend\s+fun\s+updateSettings\(""",
                ),
                expectedServerTransactions = 3,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/RateLimitStatsQuery.kt",
                entries = listOf(
                    """suspend\s+fun\s+RateLimitStatsRepository\.summarize\(""",
                    """suspend\s+fun\s+RateLimitStatsRepository\.dashboardSnapshot\(""",
                    """suspend\s+fun\s+RateLimitStatsRepository\.lastSnapshotAt\(""",
                ),
                expectedServerTransactions = 3,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/RateLimitStatsWrite.kt",
                entries = listOf(
                    """suspend\s+fun\s+RateLimitStatsRepository\.recordMinute\(""",
                    """suspend\s+fun\s+RateLimitStatsRepository\.prune\(""",
                ),
                expectedServerTransactions = 2,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/AdminOperationalDataPurge.kt",
                entries = listOf("""suspend\s+fun\s+purgeAdminOperationalData\("""),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/ReportWorkflowQueries.kt",
                entries = listOf(
                    """suspend\s+fun\s+ReportWorkflow\.getMyReports\(""",
                    """suspend\s+fun\s+ReportWorkflow\.getReport\(""",
                    """suspend\s+fun\s+ReportWorkflow\.getReports\(""",
                    """suspend\s+fun\s+ReportWorkflow\.purgeResolvedOlderThan\(""",
                ),
                expectedServerTransactions = 4,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/ReportSubmission.kt",
                entries = listOf("""suspend\s+fun\s+ReportWorkflow\.createReport\("""),
                expectedServerTransactions = 2,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/NearbyQuery.kt",
                entries = listOf("""suspend\s+fun\s+NearbyRepository\.getNearby\("""),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/DeveloperAnalyticsDashboard.kt",
                entries = listOf(
                    """suspend\s+fun\s+DeveloperAnalyticsRepository\.dashboard\(""",
                    """suspend\s+fun\s+DeveloperAnalyticsRepository\.analytics\(""",
                ),
                expectedServerTransactions = 2,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/DeveloperAnalyticsHealth.kt",
                entries = listOf("""suspend\s+fun\s+DeveloperAnalyticsRepository\.health\("""),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/DeveloperAnalyticsLogs.kt",
                entries = listOf("""suspend\s+fun\s+DeveloperAnalyticsRepository\.commandLogs\("""),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/AiSettingsRepository.kt",
                entries = listOf(
                    """suspend\s+fun\s+get\(""",
                    """suspend\s+fun\s+update\(""",
                ),
                expectedServerTransactions = 2,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/AiAuditWrite.kt",
                entries = listOf(
                    """suspend\s+fun\s+AiRepository\.recordAudit\(""",
                    """suspend\s+fun\s+AiRepository\.purgeOldAuditLogs\(""",
                ),
                expectedServerTransactions = 2,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/AiAuditAdmin.kt",
                entries = listOf(
                    """suspend\s+fun\s+AiRepository\.listAuditLogsForAdmin\(""",
                    """suspend\s+fun\s+AiRepository\.auditExportRows\(""",
                ),
                expectedServerTransactions = 2,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/service/JobLease.kt",
                entries = listOf(
                    """suspend\s+fun\s+tryAcquire\(""",
                    """suspend\s+fun\s+heartbeat\(""",
                    """suspend\s+fun\s+release\(""",
                    """suspend\s+fun\s+ownerOf\(""",
                ),
                expectedServerTransactions = 4,
            ),
        )
        targets.forEach(::assertTarget)

        val aiAuditQuery = locate("src/main/kotlin/com/maodouchat/server/repository/AiAuditQuery.kt").readText()
        val start = Regex("""\bsuspend\s+fun\s+AiRepository\.getAuditLogs\(""").find(aiAuditQuery)?.range?.first
            ?: fail("找不到 suspend fun AiRepository.getAuditLogs")
        val body = aiAuditQuery.substring(start)
        assertEquals(0, BLOCKING_TX.findAll(body).count(), "AiAuditQuery.kt::getAuditLogs 不得使用阻塞 transaction {")
        assertEquals(1, SERVER_TX.findAll(body).count(), "AiAuditQuery.kt::getAuditLogs 必须使用 serverTransaction {")
    }

    private fun assertTarget(spec: TargetSpec) {
        val source = locate(spec.relative).readText()
        assertEquals(0, BLOCKING_TX.findAll(source).count(), "${spec.relative} 不得再出现阻塞 transaction {")
        assertEquals(
            spec.expectedServerTransactions,
            SERVER_TX.findAll(source).count(),
            "${spec.relative} serverTransaction 数量不符合预期",
        )
        spec.entries.forEach { pattern ->
            assertTrue(Regex(pattern).containsMatchIn(source), "${spec.relative} 缺少签名 $pattern")
        }
    }

    private fun locate(relative: String): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            File(dir, relative).takeIf(File::isFile)?.let { return it }
            File(dir, "server/$relative").takeIf(File::isFile)?.let { return it }
            dir = dir.parentFile
        }
        fail("找不到 $relative（从 user.dir=${System.getProperty("user.dir")} 向上查找均失败）")
    }

    private data class TargetSpec(
        val relative: String,
        val entries: List<String>,
        val expectedServerTransactions: Int,
    )

    private companion object {
        val BLOCKING_TX = Regex("""\btransaction[ \t]*\{""")
        val SERVER_TX = Regex("""\bserverTransaction[ \t]*\{""")
    }
}
