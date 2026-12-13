package com.maodouchat.server.repository

import com.maodouchat.server.db.ModerationAuditLog
import com.maodouchat.server.db.Reports
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.model.CreateReportRequest
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 第 21 轮举报链行为快照：举报列表字段、状态流转、审核动作副作用。
 * 切换 `suspend` + `serverTransaction` 前后，这些断言必须逐字成立。
 */
class ReportWorkflowBehaviorTest {

    private var database: Database? = null

    private fun setupDatabase() {
        database = Database.connect(
            "jdbc:h2:mem:report-behavior-${UUID.randomUUID()}?;DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver",
            user = "sa",
            password = "",
        )
        initDatabase()
        transaction {
            listOf("reporter", "reporter2", "reviewer", "target").forEach { userId ->
                Users.insert {
                    it[id] = userId
                    it[name] = userId
                    it[email] = "$userId@test.local"
                    it[passwordHash] = "x"
                }
            }
        }
    }

    @AfterEach
    fun closeDatabase() {
        database?.let(TransactionManager::closeAndUnregister)
        database = null
    }

    private fun seedReport(
        id: String,
        reporterId: String = "reporter",
        status: String = "OPEN",
        createdAt: Long = 1_000L,
        actionTaken: String? = null,
        resolutionNote: String? = null,
        reviewerId: String? = null,
        resolvedAt: Long? = null,
        targetType: String = "USER",
        targetId: String = "target",
    ) {
        transaction {
            Reports.insert {
                it[Reports.id] = id
                it[Reports.reporterId] = reporterId
                it[Reports.targetType] = targetType
                it[Reports.targetId] = targetId
                it[Reports.chatId] = null
                it[Reports.messageId] = null
                it[Reports.reason] = "spam"
                it[Reports.description] = "desc-$id"
                it[Reports.status] = status
                it[Reports.reviewerId] = reviewerId
                it[Reports.resolutionNote] = resolutionNote
                it[Reports.actionTaken] = actionTaken
                it[Reports.actionAt] = resolvedAt
                it[Reports.createdAt] = createdAt
                it[Reports.resolvedAt] = resolvedAt
            }
        }
    }

    @Test
    fun `my reports expose all fields and sort newest first`() = runBlocking {
        setupDatabase()
        val repository = ReportWorkflow()
        seedReport("newer", createdAt = 3_000L)
        seedReport("older", createdAt = 1_000L)
        seedReport("other", reporterId = "reporter2", createdAt = 2_000L)

        val mine = repository.getMyReports("reporter")
        assertEquals(listOf("newer", "older"), mine.map { it.id })
        val first = mine.first()
        assertEquals("reporter", first.reporterId)
        assertEquals("USER", first.targetType)
        assertEquals("target", first.targetId)
        assertEquals("spam", first.reason)
        assertEquals("desc-newer", first.description)
        assertEquals("OPEN", first.status)
        assertEquals(3_000L, first.createdAt)
        assertNull(first.reviewerId)
        assertNull(first.resolutionNote)
        assertNull(first.actionTaken)
        assertNull(first.resolvedAt)
        assertEquals(setOf("newer", "older"), repository.getMyReports("reporter", limit = 2).map { it.id }.toSet())
        assertEquals(emptyList(), repository.getMyReports("nobody"))
    }

    @Test
    fun `admin report list filters by status and respects limit offset`() = runBlocking {
        setupDatabase()
        val repository = ReportWorkflow()
        seedReport("open1", createdAt = 1_000L)
        seedReport("open2", createdAt = 2_000L)
        seedReport("resolved", status = "RESOLVED", createdAt = 3_000L, actionTaken = "NO_ACTION")
        seedReport("rejected", status = "REJECTED", createdAt = 4_000L)

        assertEquals(
            listOf("rejected", "resolved"),
            repository.getReports(null).filter { it.status in FINAL_STATUSES }.map { it.id },
        )
        assertEquals(listOf("open2", "open1"), repository.getReports("OPEN").map { it.id })
        // "ALL" 与 null 等价，列表按 createdAt 倒序
        assertEquals(
            listOf("rejected", "resolved", "open2", "open1"),
            repository.getReports("ALL").map { it.id },
        )
        assertEquals(
            listOf("open2", "open1"),
            repository.getReports(null, limit = 2, offset = 2).map { it.id },
        )
    }

    @Test
    fun `status update writes reviewer note audit and cannot flip an actioned report`() = runBlocking {
        setupDatabase()
        val repository = ReportWorkflow()
        seedReport("r1")

        val result = repository.updateReportStatus("r1", "reviewer", "IN_REVIEW", "looking")
        assertTrue(result is UpdateResult.Success)
        val updated = (result as UpdateResult.Success).report
        assertEquals("IN_REVIEW", updated.status)
        assertEquals("reviewer", updated.reviewerId)
        assertEquals("looking", updated.resolutionNote)
        assertNull(updated.resolvedAt, "IN_REVIEW 不是终态")
        transaction {
            val audit = ModerationAuditLog.selectAll()
                .where { ModerationAuditLog.action eq "REPORT_STATUS_UPDATE" }
                .single()
            assertEquals("reviewer", audit[ModerationAuditLog.actorId])
            assertEquals("target", audit[ModerationAuditLog.userId])
            assertTrue("before=OPEN; after=IN_REVIEW" in audit[ModerationAuditLog.detail].orEmpty())
        }

        val resolved = repository.updateReportStatus("r1", "reviewer", "RESOLVED", "done")
        assertTrue(resolved is UpdateResult.Success)
        assertTrue((resolved as UpdateResult.Success).report.resolvedAt != null)

        // 无效状态 / 不存在 / 已处置翻转 均失败
        assertTrue(repository.updateReportStatus("r1", "reviewer", "BOGUS", null) is UpdateResult.Failure)
        assertTrue(repository.updateReportStatus("missing", "reviewer", "OPEN", null) is UpdateResult.Failure)
        seedReport("actioned", status = "RESOLVED", actionTaken = "NO_ACTION", resolvedAt = 5_000L)
        val flipped = repository.updateReportStatus("actioned", "reviewer", "REJECTED", null)
        assertTrue(flipped is UpdateResult.Failure)
        assertEquals("已处置的举报不能变更状态", (flipped as UpdateResult.Failure).message)
    }

    @Test
    fun `action is recorded only after the business callback succeeds`() = runBlocking {
        setupDatabase()
        val repository = ReportWorkflow()
        seedReport("r-action")
        var calls = 0

        val failed = repository.executeActionAfterBusinessSuccess(
            reportId = "r-action",
            reviewerId = "reviewer",
            action = "NO_ACTION",
            resolutionNote = "retry me",
        ) {
            calls++
            false
        }
        assertTrue(failed is ExecuteActionResult.BusinessActionFailed)
        assertEquals(1, calls, "回调必须被调用")
        transaction {
            val row = Reports.selectAll().where { Reports.id eq "r-action" }.single()
            assertEquals("OPEN", row[Reports.status])
            assertNull(row[Reports.actionTaken])
            assertNull(row[Reports.resolvedAt])
        }
        assertEquals(0L, transaction {
            ModerationAuditLog.selectAll().where { ModerationAuditLog.action eq "REPORT_ACTION_APPLIED" }.count()
        })

        val completed = repository.executeActionAfterBusinessSuccess(
            reportId = "r-action",
            reviewerId = "reviewer",
            action = "NO_ACTION",
            resolutionNote = "retry me",
        ) {
            calls++
            true
        }
        assertTrue(completed is ExecuteActionResult.Completed)
        val done = (completed as ExecuteActionResult.Completed).report
        assertEquals("RESOLVED", done.status)
        assertEquals("NO_ACTION", done.actionTaken)
        assertEquals("reviewer", done.reviewerId)
        assertEquals("retry me", done.resolutionNote, "空备注必须继承原备注")
        assertEquals(2, calls)
        transaction {
            val audit = ModerationAuditLog.selectAll()
                .where { ModerationAuditLog.action eq "REPORT_ACTION_APPLIED" }
                .single()
            assertTrue("action=NO_ACTION" in audit[ModerationAuditLog.detail].orEmpty())
        }

        // 第二次处置必须 AlreadyDone 且不再执行业务回调
        val again = repository.executeActionAfterBusinessSuccess(
            reportId = "r-action",
            reviewerId = "reviewer",
            action = "DELETE_CONTENT",
            resolutionNote = null,
        ) {
            calls++
            true
        }
        assertTrue(again is ExecuteActionResult.AlreadyDone)
        assertEquals(2, calls, "已处置举报不得再次执行业务副作用")
        assertEquals("NO_ACTION", (again as ExecuteActionResult.AlreadyDone).report.actionTaken)
    }

    @Test
    fun `report submission lands an open row with normalized fields`() = runBlocking {
        setupDatabase()
        val repository = ReportWorkflow()
        val created = repository.createReport(
            "reporter",
            CreateReportRequest(targetType = "user", targetId = "target", reason = "  spam  ", description = "  hi  "),
        )
        assertTrue(created is CreateResult.Success)
        val report = (created as CreateResult.Success).report
        assertEquals("USER", report.targetType)
        assertEquals("spam", report.reason)
        assertEquals("hi", report.description)
        assertEquals("OPEN", report.status)
        assertNull(report.actionTaken)

        // 24h 内重复举报返回同一行（幂等去重）
        val duplicate = repository.createReport(
            "reporter",
            CreateReportRequest(targetType = "USER", targetId = "target", reason = "spam"),
        )
        assertTrue(duplicate is CreateResult.Success)
        assertEquals(report.id, (duplicate as CreateResult.Success).report.id)

        // 不能举报自己 / 不存在的用户
        val self = repository.createReport(
            "reporter",
            CreateReportRequest(targetType = "USER", targetId = "reporter", reason = "x"),
        )
        assertTrue(self is CreateResult.Failure)
        val missing = repository.createReport(
            "reporter",
            CreateReportRequest(targetType = "USER", targetId = "ghost", reason = "x"),
        )
        assertTrue(missing is CreateResult.Failure)
    }
}
