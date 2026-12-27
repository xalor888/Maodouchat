package com.maodouchat.server.repository

import com.maodouchat.server.db.UserTagAssignments
import com.maodouchat.server.db.UserTags
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach

class AnnouncementBehaviorTest {

    private var database: Database? = null
    private val dbCounter = AtomicInteger()

    private fun setupDb(): AnnouncementRepository {
        val dbUrl =
            "jdbc:h2:mem:ann-behavior-${kotlin.random.Random.nextInt(1_000_000)}-${dbCounter.incrementAndGet()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        database = Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
        return AnnouncementRepository()
    }

    @AfterEach
    fun tearDownDb() {
        database?.let { db -> TransactionManager.closeAndUnregister(db) }
        database = null
    }

    private fun insertUser(id: String, deletedAt: Long? = null) {
        transaction {
            Users.insert {
                it[Users.id] = id
                it[Users.name] = id
                it[Users.email] = "$id@test.local"
                it[Users.passwordHash] = "x"
                it[Users.deletedAt] = deletedAt
            }
        }
    }

    private fun insertTag(id: String, name: String) {
        val now = System.currentTimeMillis()
        transaction {
            UserTags.insert {
                it[UserTags.id] = id
                it[UserTags.name] = name
                it[UserTags.createdAt] = now
                it[UserTags.updatedAt] = now
            }
        }
    }

    private fun assignTag(tagId: String, userId: String) {
        val now = System.currentTimeMillis()
        transaction {
            UserTagAssignments.insert {
                it[UserTagAssignments.tagId] = tagId
                it[UserTagAssignments.userId] = userId
                it[UserTagAssignments.createdAt] = now
            }
        }
    }

    @Test
    fun `lifecycle state transitions preserve CAS guards and fields`() = runBlocking {
        val repo = setupDb()
        val now = System.currentTimeMillis()
        val futureStart = now + 60_000L
        val futureEnd = now + 120_000L

        val scheduled = repo.create(
            title = "Scheduled Notice",
            content = "Maintenance soon",
            level = "warning",
            targetAudience = "all",
            targetTagId = null,
            startsAt = futureStart,
            expiresAt = futureEnd,
            createdBy = "admin",
            asDraft = false,
        )
        assertEquals("SCHEDULED", scheduled.status)
        assertEquals("WARNING", scheduled.level)
        assertEquals("ALL", scheduled.targetAudience)
        assertNull(scheduled.publishedAt)
        assertFalse(repo.delete(scheduled.id))
        assertFalse(repo.delete("missing"))

        assertNull(repo.update("missing", "x", null, null, null, null, null, null))
        assertNull(repo.update(scheduled.id, "bad-window", null, null, null, null, futureEnd, futureStart))

        val promoted = repo.update(
            id = scheduled.id,
            title = "Active Notice",
            content = null,
            level = null,
            targetAudience = null,
            targetTagId = null,
            startsAt = now - 1_000L,
            expiresAt = futureEnd,
        )
        assertNotNull(promoted)
        assertEquals("ACTIVE", promoted.status)
        assertEquals("Active Notice", promoted.title)
        assertNotNull(promoted.publishedAt)

        val keptActive = repo.update(
            id = scheduled.id,
            title = null,
            content = "Updated content",
            level = null,
            targetAudience = null,
            targetTagId = null,
            startsAt = futureStart,
            expiresAt = futureEnd + 60_000L,
        )
        assertEquals("ACTIVE", keptActive?.status)
        assertEquals("Updated content", keptActive?.content)

        val republished = repo.publish(scheduled.id, "admin")
        assertEquals("ACTIVE", republished?.status)
        assertNotNull(republished?.publishedAt)

        val draft = repo.create(
            title = "Draft",
            content = "Body",
            level = "info",
            targetAudience = "all",
            targetTagId = null,
            startsAt = now,
            expiresAt = futureEnd,
            createdBy = "admin",
            asDraft = true,
        )
        assertNull(repo.cancel(draft.id, "admin"))
        assertNull(repo.cancel("missing", "admin"))
        assertNull(repo.publish("missing", "admin"))

        val cancelled = repo.cancel(scheduled.id, "operator-1")
        assertNotNull(cancelled)
        assertEquals("CANCELLED", cancelled.status)
        assertNotNull(cancelled.cancelledAt)
        assertNull(repo.cancel(scheduled.id, "operator-2"))
        assertNull(repo.publish(scheduled.id, "admin"))
        assertNull(repo.update(scheduled.id, "revive", null, null, null, null, null, null))
        assertFalse(repo.delete(scheduled.id))
        assertTrue(repo.delete(draft.id))
        assertNull(repo.get(draft.id))
    }

    @Test
    fun `queries filter status, search keyword, audience, and stats accurately`() = runBlocking {
        val repo = setupDb()
        insertUser("u-active-1")
        insertUser("u-active-2")
        insertUser("u-deleted", deletedAt = 1_000L)
        insertTag("tag-beta", "beta")
        assignTag("tag-beta", "u-active-1")

        val now = 100_000L
        val activeAll = repo.create(
            title = "Alpha broadcast",
            content = "hello world",
            level = "INFO",
            targetAudience = "ALL",
            targetTagId = null,
            startsAt = now - 5_000L,
            expiresAt = now + 5_000L,
            createdBy = "admin",
        )
        val activeTagged = repo.create(
            title = "Beta release",
            content = "special needle",
            level = "INFO",
            targetAudience = "TAGGED",
            targetTagId = "tag-beta",
            startsAt = now - 1_000L,
            expiresAt = now + 5_000L,
            createdBy = "admin",
        )
        val taggedNoId = repo.create(
            title = "Orphan tagged",
            content = "nobody sees this",
            level = "INFO",
            targetAudience = "TAGGED",
            targetTagId = null,
            startsAt = now - 1_000L,
            expiresAt = now + 5_000L,
            createdBy = "admin",
        )
        val futureScheduled = repo.create(
            title = "Future notice",
            content = "later",
            level = "INFO",
            targetAudience = "ALL",
            targetTagId = null,
            startsAt = System.currentTimeMillis() + 60_000L,
            expiresAt = System.currentTimeMillis() + 120_000L,
            createdBy = "admin",
        )

        assertEquals("ACTIVE", repo.get(activeAll.id, now = now)?.status)
        assertEquals("EXPIRED", repo.get(activeAll.id, now = now + 10_000L)?.status)
        assertNull(repo.get("missing", now = now))

        assertEquals(
            setOf(activeAll.id, activeTagged.id, taggedNoId.id),
            repo.list(status = "ACTIVE", now = now).map { row -> row.id }.toSet(),
        )
        assertEquals(listOf(futureScheduled.id), repo.list(status = "SCHEDULED", now = now).map { row -> row.id })
        assertEquals(listOf(activeTagged.id), repo.list(query = "needle", now = now).map { row -> row.id })
        assertEquals(2, repo.list(limit = 2, offset = 0, now = now).size)
        assertEquals(2, repo.list(limit = 2, offset = 2, now = now).size)

        assertEquals(
            listOf(activeAll.id, activeTagged.id),
            repo.activeForUser("u-active-1", now, listOf("tag-beta")).map { row -> row.id },
        )
        assertEquals(
            listOf(activeAll.id),
            repo.activeForUser("u-active-2", now, emptyList()).map { row -> row.id },
        )
        assertTrue(repo.activeForUser("u-active-1", now - 10_000L, listOf("tag-beta")).isEmpty())

        assertNull(repo.stats("missing"))
        val allStats = repo.stats(activeAll.id)
        assertEquals(2L, allStats?.recipientCount)
        assertEquals("ALL", allStats?.audience)
        val taggedStats = repo.stats(activeTagged.id)
        assertEquals(1L, taggedStats?.recipientCount)
        assertEquals("tag-beta", taggedStats?.targetTagId)
        assertEquals(0L, repo.stats(taggedNoId.id)?.recipientCount)
    }

    @Test
    fun `repository follows newly connected database across serverTransaction calls`() = runBlocking {
        val firstRepo = setupDb()
        val firstCreated = firstRepo.create(
            title = "First DB row",
            content = "only in first db",
            level = "INFO",
            targetAudience = "ALL",
            targetTagId = null,
            startsAt = 1_000L,
            expiresAt = 2_000L,
            createdBy = "admin",
        )
        assertNotNull(firstRepo.get(firstCreated.id, now = 1_500L))
        tearDownDb()

        val secondRepo = setupDb()
        assertNull(secondRepo.get(firstCreated.id, now = 1_500L))
        assertTrue(secondRepo.list(now = 1_500L).isEmpty())
        val secondCreated = secondRepo.create(
            title = "Second DB row",
            content = "only in second db",
            level = "INFO",
            targetAudience = "ALL",
            targetTagId = null,
            startsAt = 1_000L,
            expiresAt = 2_000L,
            createdBy = "admin",
        )
        assertEquals("Second DB row", secondRepo.get(secondCreated.id, now = 1_500L)?.title)
    }
}
