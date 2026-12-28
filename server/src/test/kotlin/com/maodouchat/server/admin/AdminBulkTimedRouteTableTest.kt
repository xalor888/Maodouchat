package com.maodouchat.server.admin

import com.maodouchat.server.db.ModerationAuditLog
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.plugins.ADMIN_BULK_TIMED_ROUTES
import com.maodouchat.server.plugins.AdminBulkTimedContext
import com.maodouchat.server.plugins.AdminBulkTimedMode
import com.maodouchat.server.plugins.AdminBulkTimedParseOrder
import com.maodouchat.server.plugins.AdminBulkTimedResponseShape
import com.maodouchat.server.plugins.AdminBulkTimedServiceOp
import com.maodouchat.server.plugins.AdminBulkTimedSpec
import com.maodouchat.server.plugins.MAX_ADMIN_SUSPEND_MS
import com.maodouchat.server.plugins.buildResponse
import com.maodouchat.server.repository.UserDispositionField
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.service.DispositionService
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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AdminBulkTimedRouteTableTest {

    private var database: Database? = null
    private val dbUrl =
        "jdbc:h2:mem:admin-bulk-timed-${kotlin.random.Random.nextInt(1_000_000)}-${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1"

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
        val mode: AdminBulkTimedMode,
        val parseOrder: AdminBulkTimedParseOrder,
        val field: UserDispositionField,
        val serviceOp: AdminBulkTimedServiceOp,
        val auditAction: String,
        val daysMin: Int? = null,
        val daysMax: Int? = null,
        val parseReasonCode: Boolean = false,
        val untilKeys: List<String>? = null,
        val coerceNegativeToZero: Boolean? = null,
        val maxOffsetMs: Long? = null,
        val errorMessage: String? = null,
        val sampleDetail: String,
        val revokeReason: String? = null,
        val responseKeys: List<String>,
        val responseShape: AdminBulkTimedResponseShape,
    )

    private val expectedSpecs = listOf(
        ExpectedSpec(
            path = "/users/bulk-message-restrict-days",
            mode = AdminBulkTimedMode.DAYS,
            parseOrder = AdminBulkTimedParseOrder.DAYS_THEN_IDS,
            field = UserDispositionField.MESSAGE,
            serviceOp = AdminBulkTimedServiceOp.EXTEND,
            auditAction = "ADMIN_BULK_MSG_RESTRICT_DAYS",
            daysMin = 1,
            daysMax = DispositionService.MAX_MESSAGE_RESTRICT_DAYS,
            sampleDetail = "days=7 until=123456",
            revokeReason = null,
            responseKeys = listOf("ok", "updated", "skipped", "until", "days", "count"),
            responseShape = AdminBulkTimedResponseShape.UPDATED_WITH_UNTIL_AND_DAYS,
        ),
        ExpectedSpec(
            path = "/users/bulk-set-message-restrict-until",
            mode = AdminBulkTimedMode.UNTIL,
            parseOrder = AdminBulkTimedParseOrder.IDS_THEN_UNTIL,
            field = UserDispositionField.MESSAGE,
            serviceOp = AdminBulkTimedServiceOp.SET,
            auditAction = "ADMIN_BULK_SET_MSG_RESTRICT_UNTIL",
            untilKeys = listOf("until", "untilMs"),
            coerceNegativeToZero = true,
            maxOffsetMs = DispositionService.MAX_MESSAGE_RESTRICT_DAYS * 86_400_000L,
            errorMessage = "禁发消息截止时间无效",
            sampleDetail = "until=999999",
            revokeReason = null,
            responseKeys = listOf("ok", "updated", "skipped", "until", "count"),
            responseShape = AdminBulkTimedResponseShape.UPDATED_WITH_UNTIL,
        ),
        ExpectedSpec(
            path = "/users/bulk-suspend-days",
            mode = AdminBulkTimedMode.DAYS,
            parseOrder = AdminBulkTimedParseOrder.IDS_THEN_DAYS,
            field = UserDispositionField.SUSPEND,
            serviceOp = AdminBulkTimedServiceOp.EXTEND,
            auditAction = "ADMIN_BULK_SUSPEND_DAYS",
            daysMin = 1,
            daysMax = 365,
            sampleDetail = "days=7;until=123456",
            revokeReason = "admin bulk suspend days",
            responseKeys = listOf("ok", "updated", "skipped", "until", "days", "count"),
            responseShape = AdminBulkTimedResponseShape.UPDATED_WITH_UNTIL_AND_DAYS,
        ),
        ExpectedSpec(
            path = "/users/bulk-set-suspend-until",
            mode = AdminBulkTimedMode.UNTIL,
            parseOrder = AdminBulkTimedParseOrder.UNTIL_THEN_IDS,
            field = UserDispositionField.SUSPEND,
            serviceOp = AdminBulkTimedServiceOp.SET,
            auditAction = "ADMIN_BULK_SET_SUSPEND_UNTIL",
            untilKeys = listOf("suspendedUntil", "until"),
            coerceNegativeToZero = false,
            maxOffsetMs = MAX_ADMIN_SUSPEND_MS,
            errorMessage = "suspendedUntil invalid",
            sampleDetail = "until=999999",
            revokeReason = "admin bulk suspend until",
            responseKeys = listOf("ok", "updated", "skipped", "count", "suspendedUntil"),
            responseShape = AdminBulkTimedResponseShape.UPDATED_WITH_COUNT_AND_SUSPENDED_UNTIL,
        ),
        ExpectedSpec(
            path = "/users/bulk-post-restrict",
            mode = AdminBulkTimedMode.DAYS,
            parseOrder = AdminBulkTimedParseOrder.IDS_THEN_DAYS,
            field = UserDispositionField.POST,
            serviceOp = AdminBulkTimedServiceOp.EXTEND,
            auditAction = "ADMIN_BULK_POST_RESTRICT",
            daysMin = 0,
            daysMax = DispositionService.MAX_POST_RESTRICT_DAYS,
            sampleDetail = "days=7;until=123456",
            revokeReason = null,
            responseKeys = listOf("ok", "updated", "skipped", "until", "days", "count"),
            responseShape = AdminBulkTimedResponseShape.UPDATED_WITH_UNTIL_AND_DAYS,
        ),
        ExpectedSpec(
            path = "/users/bulk-message-restrict",
            mode = AdminBulkTimedMode.DAYS,
            parseOrder = AdminBulkTimedParseOrder.IDS_THEN_DAYS,
            field = UserDispositionField.MESSAGE,
            serviceOp = AdminBulkTimedServiceOp.EXTEND,
            auditAction = "ADMIN_BULK_MESSAGE_RESTRICT",
            daysMin = 0,
            daysMax = DispositionService.MAX_MESSAGE_RESTRICT_DAYS,
            sampleDetail = "days=7;until=123456",
            revokeReason = null,
            responseKeys = listOf("ok", "updated", "skipped", "until", "count"),
            responseShape = AdminBulkTimedResponseShape.UPDATED_WITH_UNTIL,
        ),
        ExpectedSpec(
            path = "/users/bulk-ban",
            mode = AdminBulkTimedMode.DAYS,
            parseOrder = AdminBulkTimedParseOrder.IDS_THEN_DAYS,
            field = UserDispositionField.SUSPEND,
            serviceOp = AdminBulkTimedServiceOp.EXTEND,
            auditAction = "ADMIN_BULK_BAN",
            daysMin = 1,
            daysMax = DispositionService.MAX_BAN_DAYS,
            parseReasonCode = true,
            sampleDetail = "days=7;reason=SPAM",
            revokeReason = "admin bulk ban",
            responseKeys = listOf("ok", "banned", "skipped", "until", "count"),
            responseShape = AdminBulkTimedResponseShape.BANNED_WITH_UNTIL,
        ),
    )

    @Test
    fun `table has no duplicate paths and contains all seven expected routes`() {
        val paths = ADMIN_BULK_TIMED_ROUTES.map(AdminBulkTimedSpec::path)
        assertEquals(paths.size, paths.toSet().size, "ADMIN_BULK_TIMED_ROUTES contains duplicate paths")
        assertEquals(7, ADMIN_BULK_TIMED_ROUTES.size)
        assertEquals(expectedSpecs.map(ExpectedSpec::path).toSet(), paths.toSet())

        val auditActions = ADMIN_BULK_TIMED_ROUTES.map(AdminBulkTimedSpec::auditAction)
        assertEquals(auditActions.size, auditActions.toSet().size, "auditAction must be unique across specs")
    }

    @Test
    fun `each spec matches exact bounds parseOrder serviceOp detail separator revokeEffect and response keys`() {
        val byPath = ADMIN_BULK_TIMED_ROUTES.associateBy(AdminBulkTimedSpec::path)
        val sampleCtx = AdminBulkTimedContext(
            ids = listOf("u1"),
            days = 7,
            until = 999_999L,
            now = 1_000L,
            reasonCode = "SPAM",
        )

        expectedSpecs.forEach { expected ->
            val actual = byPath[expected.path] ?: error("Missing route spec: ${expected.path}")
            assertEquals(expected.mode, actual.mode, "mode mismatch for ${expected.path}")
            assertEquals(expected.parseOrder, actual.parseOrder, "parseOrder mismatch for ${expected.path}")
            assertEquals(expected.field, actual.field, "field mismatch for ${expected.path}")
            assertEquals(expected.serviceOp, actual.serviceOp, "serviceOp mismatch for ${expected.path}")
            assertEquals(expected.auditAction, actual.auditAction, "auditAction mismatch for ${expected.path}")
            assertEquals(expected.responseShape, actual.responseShape, "responseShape mismatch for ${expected.path}")

            when (expected.mode) {
                AdminBulkTimedMode.DAYS -> {
                    val rule = assertNotNull(actual.daysRule, "daysRule missing for ${expected.path}")
                    assertNull(actual.untilRule, "untilRule must be null for ${expected.path}")
                    assertEquals(expected.daysMin, rule.minDays, "minDays mismatch for ${expected.path}")
                    assertEquals(expected.daysMax, rule.maxDays, "maxDays mismatch for ${expected.path}")
                    assertEquals(expected.parseReasonCode, rule.parseReasonCode, "parseReasonCode mismatch for ${expected.path}")
                }
                AdminBulkTimedMode.UNTIL -> {
                    val rule = assertNotNull(actual.untilRule, "untilRule missing for ${expected.path}")
                    assertNull(actual.daysRule, "daysRule must be null for ${expected.path}")
                    assertEquals(expected.untilKeys, rule.keys, "until keys mismatch for ${expected.path}")
                    assertEquals(expected.coerceNegativeToZero, rule.coerceNegativeToZero, "coerceNegativeToZero mismatch for ${expected.path}")
                    assertEquals(expected.maxOffsetMs, rule.maxOffsetMs, "maxOffsetMs mismatch for ${expected.path}")
                    assertEquals(expected.errorMessage, rule.errorMessage, "errorMessage mismatch for ${expected.path}")
                }
            }

            assertEquals(
                expected.sampleDetail,
                actual.detailBuilder(sampleCtx, 123_456L),
                "detailBuilder mismatch for ${expected.path}",
            )

            if (expected.revokeReason == null) {
                assertNull(actual.revokeEffect, "revokeEffect must be null for ${expected.path}")
            } else {
                val effect = assertNotNull(actual.revokeEffect, "revokeEffect missing for ${expected.path}")
                assertEquals(expected.revokeReason, effect.disconnectReason, "disconnectReason mismatch for ${expected.path}")
            }

            val json = actual.responseShape.buildResponse(
                updated = listOf("u1"),
                skipped = listOf("missing"),
                context = sampleCtx,
            )
            assertEquals(
                expected.responseKeys,
                json.keys.toList(),
                "response keys/order mismatch for ${expected.path}",
            )
        }
    }

    @Test
    fun `until validation predicates and revokeEffect conditions preserve route semantics`() {
        val byPath = ADMIN_BULK_TIMED_ROUTES.associateBy(AdminBulkTimedSpec::path)
        val now = 1_000_000L

        val msgUntil = assertNotNull(byPath.getValue("/users/bulk-set-message-restrict-until").untilRule)
        assertFalse(msgUntil.isInvalid(0L, now, msgUntil.maxOffsetMs))
        assertTrue(msgUntil.isInvalid(1L, now, msgUntil.maxOffsetMs))
        assertTrue(msgUntil.isInvalid(now, now, msgUntil.maxOffsetMs))
        assertFalse(msgUntil.isInvalid(now + 1L, now, msgUntil.maxOffsetMs))
        assertFalse(msgUntil.isInvalid(now + msgUntil.maxOffsetMs, now, msgUntil.maxOffsetMs))
        assertTrue(msgUntil.isInvalid(now + msgUntil.maxOffsetMs + 1L, now, msgUntil.maxOffsetMs))
        // 路由先 coerceAtLeast(0L) 再校验，因此 isInvalid 本身不拦截负数
        assertFalse(msgUntil.isInvalid(-1L, now, msgUntil.maxOffsetMs))

        val suspendUntil = assertNotNull(byPath.getValue("/users/bulk-set-suspend-until").untilRule)
        assertTrue(suspendUntil.isInvalid(-1L, now, suspendUntil.maxOffsetMs))
        assertFalse(suspendUntil.isInvalid(0L, now, suspendUntil.maxOffsetMs))
        assertTrue(suspendUntil.isInvalid(1L, now, suspendUntil.maxOffsetMs))
        assertTrue(suspendUntil.isInvalid(now, now, suspendUntil.maxOffsetMs))
        assertFalse(suspendUntil.isInvalid(now + 1L, now, suspendUntil.maxOffsetMs))
        assertFalse(suspendUntil.isInvalid(now + suspendUntil.maxOffsetMs, now, suspendUntil.maxOffsetMs))
        assertTrue(suspendUntil.isInvalid(now + suspendUntil.maxOffsetMs + 1L, now, suspendUntil.maxOffsetMs))

        val suspendDaysRevoke = assertNotNull(byPath.getValue("/users/bulk-suspend-days").revokeEffect)
        assertTrue(suspendDaysRevoke.shouldRevoke(AdminBulkTimedContext(ids = listOf("u1"), days = 1, until = 0L, now = now)))

        val banRevoke = assertNotNull(byPath.getValue("/users/bulk-ban").revokeEffect)
        assertTrue(banRevoke.shouldRevoke(AdminBulkTimedContext(ids = listOf("u1"), days = 1, until = 0L, now = now, reasonCode = "BULK_BAN")))

        val suspendUntilRevoke = assertNotNull(byPath.getValue("/users/bulk-set-suspend-until").revokeEffect)
        assertFalse(suspendUntilRevoke.shouldRevoke(AdminBulkTimedContext(ids = listOf("u1"), until = 0L, now = now)))
        assertFalse(suspendUntilRevoke.shouldRevoke(AdminBulkTimedContext(ids = listOf("u1"), until = now, now = now)))
        assertTrue(suspendUntilRevoke.shouldRevoke(AdminBulkTimedContext(ids = listOf("u1"), until = now + 1L, now = now)))
    }

    @Test
    fun `apply persists extend vs set semantics and exact audit detail text on H2`() = runBlocking {
        setupDb()
        val service = UserDispositionService(UserRepository())
        val byPath = ADMIN_BULK_TIMED_ROUTES.associateBy(AdminBulkTimedSpec::path)
        val now = System.currentTimeMillis()
        val existingLong = now + 30L * 86_400_000L
        val shorter = now + 7L * 86_400_000L

        transaction {
            Users.update({ Users.id eq "u1" }) {
                it[Users.messageRestrictedUntil] = existingLong
                it[Users.postRestrictedUntil] = existingLong
                it[Users.suspendedUntil] = existingLong
            }
        }

        // EXTEND + 空格分隔: bulk-message-restrict-days 不缩短现有更长截止时间，detail 用空格
        val msgDaysSpec = byPath.getValue("/users/bulk-message-restrict-days")
        val msgDaysCtx = AdminBulkTimedContext(ids = listOf("u1", "missing"), days = 7, until = shorter, now = now)
        val msgDaysResult = msgDaysSpec.apply(service, "actor", msgDaysCtx) { e -> msgDaysSpec.detailBuilder(msgDaysCtx, e) }
        assertEquals(listOf("u1"), msgDaysResult.updated)
        assertEquals(listOf("missing"), msgDaysResult.skipped)
        transaction {
            val row = Users.selectAll().where { Users.id eq "u1" }.single()
            assertEquals(existingLong, row[Users.messageRestrictedUntil])
            val audit = ModerationAuditLog.selectAll()
                .where { (ModerationAuditLog.userId eq "u1") and (ModerationAuditLog.action eq msgDaysSpec.auditAction) }
                .single()
            assertEquals("days=7 until=$existingLong", audit[ModerationAuditLog.detail])
        }

        // SET: bulk-set-message-restrict-until 覆盖为更短时间
        val msgUntilSpec = byPath.getValue("/users/bulk-set-message-restrict-until")
        val msgUntilCtx = AdminBulkTimedContext(ids = listOf("u1"), until = shorter, now = now)
        val msgUntilResult = msgUntilSpec.apply(service, "actor", msgUntilCtx) { e -> msgUntilSpec.detailBuilder(msgUntilCtx, e) }
        assertEquals(listOf("u1"), msgUntilResult.updated)
        transaction {
            val row = Users.selectAll().where { Users.id eq "u1" }.single()
            assertEquals(shorter, row[Users.messageRestrictedUntil])
            val audit = ModerationAuditLog.selectAll()
                .where { (ModerationAuditLog.userId eq "u1") and (ModerationAuditLog.action eq msgUntilSpec.auditAction) }
                .single()
            assertEquals("until=$shorter", audit[ModerationAuditLog.detail])
        }

        // SET 清零: bulk-set-suspend-until until=0 覆盖为 0L
        val suspendUntilSpec = byPath.getValue("/users/bulk-set-suspend-until")
        val suspendUntilCtx = AdminBulkTimedContext(ids = listOf("u1"), until = 0L, now = now)
        val suspendUntilResult = suspendUntilSpec.apply(service, "actor", suspendUntilCtx) { e -> suspendUntilSpec.detailBuilder(suspendUntilCtx, e) }
        assertEquals(listOf("u1"), suspendUntilResult.updated)
        transaction {
            val row = Users.selectAll().where { Users.id eq "u1" }.single()
            assertEquals(0L, row[Users.suspendedUntil])
            val audit = ModerationAuditLog.selectAll()
                .where { (ModerationAuditLog.userId eq "u1") and (ModerationAuditLog.action eq suspendUntilSpec.auditAction) }
                .single()
            assertEquals("until=0", audit[ModerationAuditLog.detail])
        }

        // EXTEND + days=0 清零: bulk-post-restrict
        val postSpec = byPath.getValue("/users/bulk-post-restrict")
        val postCtx = AdminBulkTimedContext(ids = listOf("u1"), days = 0, until = 0L, now = now)
        val postResult = postSpec.apply(service, "actor", postCtx) { e -> postSpec.detailBuilder(postCtx, e) }
        assertEquals(listOf("u1"), postResult.updated)
        transaction {
            val row = Users.selectAll().where { Users.id eq "u1" }.single()
            assertEquals(0L, row[Users.postRestrictedUntil])
            val audit = ModerationAuditLog.selectAll()
                .where { (ModerationAuditLog.userId eq "u1") and (ModerationAuditLog.action eq postSpec.auditAction) }
                .single()
            assertEquals("days=0;until=0", audit[ModerationAuditLog.detail])
        }

        // EXTEND + reasonCode: bulk-ban
        val banSpec = byPath.getValue("/users/bulk-ban")
        val banCtx = AdminBulkTimedContext(ids = listOf("u1"), days = 3, until = shorter, now = now, reasonCode = "SPAM")
        val banResult = banSpec.apply(service, "actor", banCtx) { e -> banSpec.detailBuilder(banCtx, e) }
        assertEquals(listOf("u1"), banResult.updated)
        transaction {
            val row = Users.selectAll().where { Users.id eq "u1" }.single()
            assertEquals(shorter, row[Users.suspendedUntil])
            val audit = ModerationAuditLog.selectAll()
                .where { (ModerationAuditLog.userId eq "u1") and (ModerationAuditLog.action eq banSpec.auditAction) }
                .single()
            assertEquals("days=3;reason=SPAM", audit[ModerationAuditLog.detail])
        }

        // EXTEND + 分号分隔: bulk-suspend-days 与 bulk-message-restrict
        val suspendDaysSpec = byPath.getValue("/users/bulk-suspend-days")
        val suspendDaysCtx = AdminBulkTimedContext(ids = listOf("u1"), days = 1, until = now + 86_400_000L, now = now)
        val suspendDaysResult = suspendDaysSpec.apply(service, "actor", suspendDaysCtx) { e -> suspendDaysSpec.detailBuilder(suspendDaysCtx, e) }
        assertEquals(listOf("u1"), suspendDaysResult.updated)
        transaction {
            val audit = ModerationAuditLog.selectAll()
                .where { (ModerationAuditLog.userId eq "u1") and (ModerationAuditLog.action eq suspendDaysSpec.auditAction) }
                .single()
            // 现有 shorter(7天) > until(1天)，effective 保持为 shorter
            assertEquals("days=1;until=$shorter", audit[ModerationAuditLog.detail])
        }

        val msgToggleSpec = byPath.getValue("/users/bulk-message-restrict")
        val msgToggleCtx = AdminBulkTimedContext(ids = listOf("u1"), days = 10, until = existingLong, now = now)
        val msgToggleResult = msgToggleSpec.apply(service, "actor", msgToggleCtx) { e -> msgToggleSpec.detailBuilder(msgToggleCtx, e) }
        assertEquals(listOf("u1"), msgToggleResult.updated)
        transaction {
            val row = Users.selectAll().where { Users.id eq "u1" }.single()
            assertEquals(existingLong, row[Users.messageRestrictedUntil])
            val audit = ModerationAuditLog.selectAll()
                .where { (ModerationAuditLog.userId eq "u1") and (ModerationAuditLog.action eq msgToggleSpec.auditAction) }
                .single()
            assertEquals("days=10;until=$existingLong", audit[ModerationAuditLog.detail])
        }
    }
}
