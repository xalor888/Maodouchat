package com.maodouchat.server.repository

import com.maodouchat.server.config.AdminAccess
import com.maodouchat.server.db.BlockedUsers
import com.maodouchat.server.db.Friendships
import com.maodouchat.server.db.ModerationAuditLog
import com.maodouchat.server.db.PresenceExceptions
import com.maodouchat.server.db.Reports
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.service.AdminIdentityResolver
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PrivacyAndUserRelationBehaviorTest {

    private var database: Database? = null
    private val userRepo = UserRepository()
    private val friendRepo = FriendRepository()
    private val reportWorkflow = ReportWorkflow()

    @BeforeTest
    fun setUp() {
        val url =
            "jdbc:h2:mem:privacy-user-rel-${kotlin.random.Random.nextInt(1_000_000)}-${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1"
        database = Database.connect(url, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
        transaction {
            listOf("alice", "bob", "carol", "mod", "deleted", "admin2").forEach { id ->
                Users.insert {
                    it[Users.id] = id
                    it[Users.name] = id
                    it[Users.email] = "$id@test.local"
                    it[Users.passwordHash] = "x"
                    if (id == "mod") it[Users.isModerator] = true
                    if (id == "deleted") it[Users.deletedAt] = System.currentTimeMillis()
                }
            }
        }
    }

    @AfterTest
    fun tearDown() {
        AdminAccess.revokeAdmin("alice")
        AdminAccess.revokeAdmin("admin2")
        database?.let { TransactionManager.closeAndUnregister(it) }
        database = null
    }

    @Test
    fun `privacy transitions preserve showOnline for nobody and normalize invalid values`() = runBlocking {
        transaction {
            Users.update({ Users.id eq "alice" }) {
                it[Users.defaultPostVisibility] = "UNKNOWN"
                it[Users.onlineVisibility] = "INVALID"
                it[Users.showOnline] = true
                it[Users.showStatus] = true
            }
        }

        val initial = assertNotNull(userRepo.getPrivacy("alice"))
        assertEquals("PUBLIC", initial.defaultPostVisibility)
        assertEquals("everyone", initial.onlineVisibility)
        assertNull(userRepo.getPrivacy("missing"))
        assertNull(userRepo.updatePrivacyWithTransitions("missing", showOnline = false))

        val nobodyOnly = assertNotNull(userRepo.updatePrivacyWithTransitions("alice", onlineVisibility = "NOBODY"))
        assertTrue(nobodyOnly.privacy.showOnline)
        assertEquals("nobody", nobodyOnly.privacy.onlineVisibility)
        assertTrue(nobodyOnly.onlineRevoked)
        assertFalse(nobodyOnly.statusRevoked)

        val reopened = assertNotNull(userRepo.updatePrivacyWithTransitions("alice", showOnline = true, showStatus = false))
        assertTrue(reopened.privacy.showOnline)
        assertEquals("everyone", reopened.privacy.onlineVisibility)
        assertFalse(reopened.onlineRevoked)
        assertTrue(reopened.statusRevoked)

        val hidden = assertNotNull(userRepo.updatePrivacyWithTransitions("alice", showOnline = false))
        assertFalse(hidden.privacy.showOnline)
        assertEquals("nobody", hidden.privacy.onlineVisibility)
        assertTrue(hidden.onlineRevoked)
    }

    @Test
    fun `friendships and onlineVisibleToViewer honor symmetry blocks and exceptions`() = runBlocking {
        transaction {
            Friendships.insert {
                it[userLowId] = "alice"
                it[userHighId] = "bob"
                it[createdAt] = 1L
            }
            Friendships.insert {
                it[userLowId] = "alice"
                it[userHighId] = "carol"
                it[createdAt] = 1L
            }
            Friendships.insert {
                it[userLowId] = "alice"
                it[userHighId] = "deleted"
                it[createdAt] = 1L
            }
            BlockedUsers.insert {
                it[blockerId] = "carol"
                it[blockedId] = "alice"
            }
            PresenceExceptions.insert {
                it[ownerId] = "alice"
                it[targetId] = "carol"
                it[kind] = "ALLOW"
                it[updatedAt] = 1L
            }
        }

        assertTrue(friendRepo.areFriends("alice", "bob"))
        assertTrue(friendRepo.areFriends("bob", "alice"))
        assertFalse(friendRepo.areFriends("alice", "alice"))
        assertFalse(friendRepo.areFriends("bob", "carol"))
        assertEquals(listOf("bob"), friendRepo.listFriends("alice").map { it.id })

        assertTrue(UserRepository.onlineVisibleToViewer(true, "contacts", "alice", "bob"))
        assertFalse(UserRepository.onlineVisibleToViewer(true, "contacts", "bob", "carol"))
        assertTrue(UserRepository.onlineVisibleToViewer(true, "nobody", "alice", "carol", PresenceExceptionKind.ALLOW))
        assertFalse(UserRepository.onlineVisibleToViewer(true, "everyone", "alice", "bob", PresenceExceptionKind.DENY))
        assertFalse(UserRepository.onlineVisibleToViewer(false, "everyone", "alice", "bob", PresenceExceptionKind.ALLOW))
        assertTrue(UserRepository.onlineVisibleToViewer(false, "nobody", "alice", "alice"))

        userRepo.updatePrivacyWithTransitions("alice", showOnline = true, onlineVisibility = "nobody")
        assertTrue(userRepo.shouldBroadcastOnline("alice"))
        userRepo.updatePrivacyWithTransitions("bob", showOnline = true, onlineVisibility = "nobody")
        assertFalse(userRepo.shouldBroadcastOnline("bob"))
        userRepo.updatePrivacyWithTransitions("alice", showOnline = false)
        assertFalse(userRepo.shouldBroadcastOnline("alice"))
    }

    @Test
    fun `restrictions normalize expiry preserve longer duration and write audit atomically`() = runBlocking {
        val now = System.currentTimeMillis()
        val past = now - 60_000L
        val futureLong = now + 10L * 86_400_000L
        transaction {
            Users.update({ Users.id eq "alice" }) {
                it[Users.messageRestrictedUntil] = past
                it[Users.postRestrictedUntil] = futureLong
                it[Users.suspendedUntil] = past
            }
        }

        assertEquals(0L, userRepo.getMessageRestrictionUntil("alice"))
        assertEquals(futureLong, userRepo.getPostRestrictionUntil("alice"))
        assertEquals(0L, userRepo.getSuspendedUntil("alice"))
        assertEquals(0L, userRepo.getPostRestrictionUntil("deleted"))
        assertEquals(0L, userRepo.getSuspendedUntil("missing"))

        assertNull(userRepo.applyModerationRestriction("alice", "UNKNOWN"))
        assertNull(userRepo.applyModerationRestriction("deleted", "SUSPEND_24H"))
        assertNotNull(userRepo.applyModerationRestriction("alice", "RESTRICT_POSTS_7D"))
        assertEquals(futureLong, userRepo.getPostRestrictionUntil("alice"))
        assertNotNull(userRepo.applyModerationRestriction("alice", "RESTRICT_MESSAGES_24H"))
        assertTrue(userRepo.getMessageRestrictionUntil("alice") > now)

        val suspendUntil = now + 2L * 86_400_000L
        val postUntil = now + 3L * 86_400_000L
        val messageUntil = now + 4L * 86_400_000L
        assertTrue(userRepo.applyUserSuspension("admin", "bob", suspendUntil, "s-detail"))
        assertTrue(userRepo.applyUserPostRestriction("admin", "bob", postUntil, "p-detail"))
        assertTrue(userRepo.applyUserMessageRestriction("admin", "bob", messageUntil, "m-detail"))
        assertFalse(userRepo.applyUserSuspension("admin", "deleted", suspendUntil, "ignored"))
        assertFalse(userRepo.applyUserPostRestriction("admin", "missing", postUntil, "ignored"))
        assertFalse(userRepo.applyUserMessageRestriction("admin", "deleted", messageUntil, "ignored"))

        transaction {
            val bob = Users.selectAll().where { Users.id eq "bob" }.single()
            assertEquals(suspendUntil, bob[Users.suspendedUntil])
            assertEquals(postUntil, bob[Users.postRestrictedUntil])
            assertEquals(messageUntil, bob[Users.messageRestrictedUntil])
            val actions = ModerationAuditLog.selectAll()
                .where { ModerationAuditLog.userId eq "bob" }
                .map { it[ModerationAuditLog.action] }
                .toSet()
            assertEquals(setOf("ADMIN_STATUS_UPDATE", "ADMIN_POST_RESTRICT", "ADMIN_MESSAGE_RESTRICT"), actions)
            assertTrue(
                ModerationAuditLog.selectAll()
                    .where { ModerationAuditLog.userId inList listOf("deleted", "missing") }
                    .empty(),
            )
        }
    }

    @Test
    fun `inTx moderation helpers run inside executeActionAfterBusinessSuccess without nesting`() = runBlocking {
        transaction {
            Users.update({ Users.id eq "deleted" }) {
                it[Users.isModerator] = true
            }
            Reports.insert {
                it[id] = "rep-mod"
                it[reporterId] = "alice"
                it[targetType] = "USER"
                it[targetId] = "mod"
                it[reason] = "spam"
                it[status] = "OPEN"
                it[createdAt] = 1L
            }
            Reports.insert {
                it[id] = "rep-bob"
                it[reporterId] = "alice"
                it[targetType] = "USER"
                it[targetId] = "bob"
                it[reason] = "spam"
                it[status] = "OPEN"
                it[createdAt] = 2L
            }
        }

        assertTrue(userRepo.isModerator("mod"))
        assertFalse(userRepo.isModerator("deleted"))
        assertFalse(userRepo.isModerator("missing"))

        val blockedMod = reportWorkflow.executeActionAfterBusinessSuccess(
            reportId = "rep-mod",
            reviewerId = "alice",
            action = "SUSPEND_24H",
            resolutionNote = null,
            businessAction = {
                if (AdminIdentityResolver.resolveInTx("mod", userRepo).hasContentModerationAccess) {
                    false
                } else {
                    userRepo.applyModerationRestrictionInTx("mod", "SUSPEND_24H") != null
                }
            },
        )
        assertIs<ExecuteActionResult.BusinessActionFailed>(blockedMod)
        assertEquals(0L, userRepo.getSuspendedUntil("mod"))

        val applied = reportWorkflow.executeActionAfterBusinessSuccess(
            reportId = "rep-bob",
            reviewerId = "alice",
            action = "SUSPEND_24H",
            resolutionNote = "ok",
            businessAction = {
                if (AdminIdentityResolver.resolveInTx("bob", userRepo).hasContentModerationAccess) {
                    false
                } else {
                    userRepo.applyModerationRestrictionInTx("bob", "SUSPEND_24H") != null
                }
            },
        )
        assertIs<ExecuteActionResult.Completed>(applied)
        assertTrue(userRepo.getSuspendedUntil("bob") > System.currentTimeMillis())
    }

    @Test
    fun `bulk ops and moderator admin handle empty ids duplicates audit truncation and deleted users`() = runBlocking {
        assertEquals(
            BulkDispositionResult(emptyList(), emptyList()),
            userRepo.applyBulkDisposition("alice", emptyList(), UserDispositionField.SUSPEND, UserDispositionMode.SET, 1L, "A", { "d" }),
        )
        assertEquals(
            BulkDispositionResult(emptyList(), emptyList()),
            userRepo.applyBulkUserSettings("alice", emptyList(), UserSettingsField.SEARCHABLE, false),
        )
        assertEquals(
            BulkDispositionResult(emptyList(), emptyList()),
            userRepo.applyBulkDisableTotp("alice", emptyList()),
        )

        val now = System.currentTimeMillis()
        val longer = now + 20L * 86_400_000L
        val shorter = now + 2L * 86_400_000L
        transaction {
            Users.update({ Users.id eq "bob" }) {
                it[Users.suspendedUntil] = longer
                it[Users.totpSecret] = "sec"
                it[Users.totpEnabled] = true
                it[Users.totpBackupCodes] = "c1,c2"
            }
        }
        AdminAccess.grantAdmin("alice")
        AdminAccess.grantAdmin("admin2")

        val longDetail = "x".repeat(260)
        val bulk = userRepo.applyBulkDisposition(
            actorId = "alice",
            ids = listOf("bob", "bob", "alice", "admin2", "deleted", "missing"),
            field = UserDispositionField.SUSPEND,
            mode = UserDispositionMode.EXTEND,
            until = shorter,
            action = "BULK_TEST",
            detailFor = { longDetail },
        )
        assertEquals(listOf("bob", "bob"), bulk.updated)
        assertEquals(listOf("alice", "admin2", "deleted", "missing"), bulk.skipped)

        val settings = userRepo.applyBulkUserSettings(
            actorId = "alice",
            ids = listOf("bob", "alice", "admin2", "deleted"),
            field = UserSettingsField.SHOW_ONLINE,
            value = false,
        )
        assertEquals(listOf("bob"), settings.updated)
        assertEquals(listOf("alice", "admin2", "deleted"), settings.skipped)

        val totp = userRepo.applyBulkDisableTotp("alice", listOf("alice", "admin2", "bob", "deleted"))
        assertEquals(listOf("alice", "bob"), totp.updated)
        assertEquals(listOf("admin2", "deleted"), totp.skipped)

        assertTrue(userRepo.setModerator("alice", "carol", true))
        assertFalse(userRepo.setModerator("alice", "deleted", true))
        assertTrue(userRepo.isModerator("carol"))
        assertTrue(userRepo.disableTotp("alice", "carol"))
        assertFalse(userRepo.disableTotp("alice", "missing"))

        transaction {
            val bob = Users.selectAll().where { Users.id eq "bob" }.single()
            assertEquals(longer, bob[Users.suspendedUntil])
            assertFalse(bob[Users.showOnline])
            assertFalse(bob[Users.totpEnabled])
            assertNull(bob[Users.totpSecret])
            assertNull(bob[Users.totpBackupCodes])
            val audits = ModerationAuditLog.selectAll()
                .where { (ModerationAuditLog.userId eq "bob") and (ModerationAuditLog.action eq "BULK_TEST") }
                .toList()
            assertEquals(2, audits.size)
            assertEquals(200, audits.first()[ModerationAuditLog.detail]!!.length)
        }
    }
}
