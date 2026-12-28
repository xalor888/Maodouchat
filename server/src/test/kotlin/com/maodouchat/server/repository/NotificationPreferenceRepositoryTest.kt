package com.maodouchat.server.repository

import com.maodouchat.server.db.NotificationPreferences
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.model.NotificationSettingsRequest
import com.maodouchat.server.model.NotificationSettingsResponse
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NotificationPreferenceRepositoryTest {

    private lateinit var repo: NotificationPreferenceRepository

    @BeforeTest
    fun setUp() {
        Database.connect(
            "jdbc:h2:mem:notif_pref_${counter.incrementAndGet()};DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver",
            user = "sa",
            password = "",
        )
        initDatabase()
        repo = NotificationPreferenceRepository()
    }

    @Test
    fun `getSettings returns defaults and updateSettings ignores missing or deleted users`() = runBlocking {
        seedUser("u_deleted", deletedAt = 123L)

        assertEquals(NotificationSettingsResponse(), repo.getSettings("missing"))
        assertEquals(
            NotificationSettingsResponse(),
            repo.updateSettings("missing", NotificationSettingsRequest(soundEnabled = false)),
        )
        assertEquals(
            NotificationSettingsResponse(),
            repo.updateSettings("u_deleted", NotificationSettingsRequest(enableNotifications = false)),
        )
        assertEquals(0L, transaction { NotificationPreferences.selectAll().count() })
    }

    @Test
    fun `updateSettings derives hours from minutes, prioritizes minutes, clamps bounds, and preserves unset fields`() = runBlocking {
        seedUser("u1")

        val created = repo.updateSettings(
            userId = "u1",
            request = NotificationSettingsRequest(
                soundEnabled = false,
                dndEnabled = true,
                dndStartHour = 21,
                dndEndHour = 99,
            ),
        )
        assertFalse(created.soundEnabled)
        assertTrue(created.enableNotifications)
        assertTrue(created.dndEnabled)
        assertEquals(21 * 60, created.dndStartMinute)
        assertEquals(21, created.dndStartHour)
        assertEquals(23 * 60, created.dndEndMinute)
        assertEquals(23, created.dndEndHour)
        assertTrue(created.updatedAt > 0L)

        val updated = repo.updateSettings(
            userId = "u1",
            request = NotificationSettingsRequest(
                previewEnabled = false,
                dndStartHour = 5,
                dndStartMinute = 135,
                dndEndMinute = 2_000,
            ),
        )
        assertFalse(updated.soundEnabled)
        assertFalse(updated.previewEnabled)
        assertTrue(updated.dndEnabled)
        assertEquals(135, updated.dndStartMinute)
        assertEquals(2, updated.dndStartHour)
        assertEquals(1439, updated.dndEndMinute)
        assertEquals(23, updated.dndEndHour)

        assertEquals(updated, repo.getSettings("u1"))
    }

    @Test
    fun `getSettingsBatch deduplicates ids and falls back to defaults for absent rows`() = runBlocking {
        seedUser("u1")
        repo.updateSettings("u1", NotificationSettingsRequest(ringtoneEnabled = false))

        assertEquals(emptyMap(), repo.getSettingsBatch(emptyList()))
        val batch = repo.getSettingsBatch(listOf("u1", "u2", "u1"))
        assertEquals(setOf("u1", "u2"), batch.keys)
        assertFalse(batch.getValue("u1").ringtoneEnabled)
        assertEquals(NotificationSettingsResponse(), batch.getValue("u2"))
    }

    private fun seedUser(userId: String, deletedAt: Long? = null) {
        transaction {
            Users.insert {
                it[id] = userId
                it[name] = userId
                it[email] = "$userId@example.com"
                it[passwordHash] = "hash"
                it[Users.deletedAt] = deletedAt
            }
        }
    }

    companion object {
        private val counter = AtomicInteger()
    }
}
