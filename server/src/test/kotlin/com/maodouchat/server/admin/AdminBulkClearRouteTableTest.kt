package com.maodouchat.server.admin

import com.maodouchat.server.db.ModerationAuditLog
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.plugins.ADMIN_BULK_CLEAR_ROUTES
import com.maodouchat.server.plugins.AdminBulkClearKind
import com.maodouchat.server.plugins.AdminBulkClearSpec
import com.maodouchat.server.repository.UserDispositionField
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.service.UserDispositionService
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import org.junit.jupiter.api.AfterEach
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals

class AdminBulkClearRouteTableTest {

    private var database: Database? = null
    private val dbUrl =
        "jdbc:h2:mem:admin-bulk-clear-${kotlin.random.Random.nextInt(1_000_000)}-${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1"

    private fun setupDb() {
        database = Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
        transaction {
            Users.insert {
                it[Users.id] = "u1"
                it[Users.name] = "u1"
                it[Users.email] = "u1@test.local"
                it[Users.passwordHash] = "x"
            }
        }
    }

    @AfterEach
    fun tearDownDb() {
        database?.let { TransactionManager.closeAndUnregister(it) }
        database = null
    }

    private data class ExpectedSpec(
        val path: String,
        val kind: AdminBulkClearKind,
        val field: UserDispositionField,
        val auditAction: String,
        val auditDetail: String,
    )

    private val expectedSpecs = listOf(
        ExpectedSpec(
            path = "/users/bulk-message-unrestrict",
            kind = AdminBulkClearKind.MESSAGE_UNRESTRICT,
            field = UserDispositionField.MESSAGE,
            auditAction = "ADMIN_BULK_MESSAGE_UNRESTRICT",
            auditDetail = "cleared",
        ),
        ExpectedSpec(
            path = "/users/bulk-clear-message-restrict",
            kind = AdminBulkClearKind.CLEAR_MESSAGE_RESTRICT,
            field = UserDispositionField.MESSAGE,
            auditAction = "ADMIN_BULK_CLEAR_MSG_RESTRICT",
            auditDetail = "cleared",
        ),
        ExpectedSpec(
            path = "/users/bulk-post-unrestrict",
            kind = AdminBulkClearKind.POST_UNRESTRICT,
            field = UserDispositionField.POST,
            auditAction = "ADMIN_BULK_POST_UNRESTRICT",
            auditDetail = "cleared",
        ),
        ExpectedSpec(
            path = "/users/bulk-clear-post-restrict",
            kind = AdminBulkClearKind.CLEAR_POST_RESTRICT,
            field = UserDispositionField.POST,
            auditAction = "ADMIN_BULK_CLEAR_POST_RESTRICT",
            auditDetail = "cleared",
        ),
        ExpectedSpec(
            path = "/users/bulk-clear-all-restrictions",
            kind = AdminBulkClearKind.CLEAR_ALL_RESTRICTIONS,
            field = UserDispositionField.ALL,
            auditAction = "ADMIN_BULK_CLEAR_ALL_RESTRICTIONS",
            auditDetail = "cleared msg+post+suspend",
        ),
        ExpectedSpec(
            path = "/users/bulk-clear-message-and-post-restrict",
            kind = AdminBulkClearKind.CLEAR_MESSAGE_AND_POST_RESTRICT,
            field = UserDispositionField.MESSAGE_AND_POST,
            auditAction = "ADMIN_BULK_CLEAR_MSG_AND_POST_RESTRICT",
            auditDetail = "cleared",
        ),
        ExpectedSpec(
            path = "/users/bulk-clear-suspend",
            kind = AdminBulkClearKind.CLEAR_SUSPEND,
            field = UserDispositionField.SUSPEND,
            auditAction = "ADMIN_BULK_CLEAR_SUSPEND",
            auditDetail = "cleared",
        ),
        ExpectedSpec(
            path = "/users/bulk-unban",
            kind = AdminBulkClearKind.UNBAN,
            field = UserDispositionField.SUSPEND,
            auditAction = "ADMIN_BULK_UNBAN",
            auditDetail = "cleared suspension",
        ),
    )

    @Test
    fun `table has no duplicate paths and contains all eight expected routes`() {
        val paths = ADMIN_BULK_CLEAR_ROUTES.map(AdminBulkClearSpec::path)
        assertEquals(paths.size, paths.toSet().size, "ADMIN_BULK_CLEAR_ROUTES contains duplicate paths")
        assertEquals(8, ADMIN_BULK_CLEAR_ROUTES.size)
        assertEquals(expectedSpecs.map(ExpectedSpec::path).toSet(), paths.toSet())
    }

    @Test
    fun `each spec matches exact kind field auditAction and fixed auditDetail contract`() {
        val byPath = ADMIN_BULK_CLEAR_ROUTES.associateBy(AdminBulkClearSpec::path)

        expectedSpecs.forEach { expected ->
            val actual = byPath[expected.path] ?: error("Missing route spec: ${expected.path}")
            assertEquals(expected.kind, actual.kind, "kind mismatch for ${expected.path}")
            assertEquals(expected.field, actual.field, "field mismatch for ${expected.path}")
            assertEquals(expected.auditAction, actual.auditAction, "auditAction mismatch for ${expected.path}")
            listOf(0, 1, 42).forEach { count ->
                assertEquals(
                    expected.auditDetail,
                    actual.auditDetail(count),
                    "auditDetail mismatch for ${expected.path} (count=$count)",
                )
            }
        }

        val auditActions = ADMIN_BULK_CLEAR_ROUTES.map(AdminBulkClearSpec::auditAction)
        assertEquals(auditActions.size, auditActions.toSet().size, "auditAction must be unique across specs")
        assertEquals(AdminBulkClearKind.entries.toSet(), ADMIN_BULK_CLEAR_ROUTES.map(AdminBulkClearSpec::kind).toSet())
    }

    @Test
    fun `each spec apply clears only its expected disposition field and writes exact audit entry`() = runBlocking {
        setupDb()
        val service = UserDispositionService(UserRepository())
        val future = System.currentTimeMillis() + 7L * 86_400_000L

        ADMIN_BULK_CLEAR_ROUTES.forEach { spec ->
            transaction {
                Users.update({ Users.id eq "u1" }) {
                    it[Users.messageRestrictedUntil] = future
                    it[Users.postRestrictedUntil] = future
                    it[Users.suspendedUntil] = future
                }
            }

            val outcome = spec.apply(service, "actor", listOf("u1", "missing"))
            assertEquals(listOf("u1"), outcome.updated, "updated mismatch for ${spec.path}")
            assertEquals(listOf("missing"), outcome.skipped, "skipped mismatch for ${spec.path}")

            val expectedMsg = when (spec.field) {
                UserDispositionField.MESSAGE,
                UserDispositionField.MESSAGE_AND_POST,
                UserDispositionField.ALL,
                -> 0L
                UserDispositionField.POST,
                UserDispositionField.SUSPEND,
                -> future
            }
            val expectedPost = when (spec.field) {
                UserDispositionField.POST,
                UserDispositionField.MESSAGE_AND_POST,
                UserDispositionField.ALL,
                -> 0L
                UserDispositionField.MESSAGE,
                UserDispositionField.SUSPEND,
                -> future
            }
            val expectedSuspend = when (spec.field) {
                UserDispositionField.SUSPEND,
                UserDispositionField.ALL,
                -> 0L
                UserDispositionField.MESSAGE,
                UserDispositionField.POST,
                UserDispositionField.MESSAGE_AND_POST,
                -> future
            }

            transaction {
                val row = Users.selectAll().where { Users.id eq "u1" }.single()
                assertEquals(expectedMsg, row[Users.messageRestrictedUntil], "messageRestrictedUntil mismatch for ${spec.path}")
                assertEquals(expectedPost, row[Users.postRestrictedUntil], "postRestrictedUntil mismatch for ${spec.path}")
                assertEquals(expectedSuspend, row[Users.suspendedUntil], "suspendedUntil mismatch for ${spec.path}")

                val audit = ModerationAuditLog.selectAll()
                    .where { (ModerationAuditLog.userId eq "u1") and (ModerationAuditLog.action eq spec.auditAction) }
                    .single()
                assertEquals("actor", audit[ModerationAuditLog.actorId], "actorId mismatch for ${spec.path}")
                assertEquals(spec.auditDetail(1), audit[ModerationAuditLog.detail], "audit detail mismatch for ${spec.path}")
            }
        }
    }
}
