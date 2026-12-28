package com.maodouchat.util

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.domain.groups.ChannelPublisherSettings
import com.maodouchat.domain.groups.ChannelPublisherSyncEntry
import com.maodouchat.network.TokenManager
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChannelPublisherPreferencesTest {

    private lateinit var context: Context
    private lateinit var tokenManager: TokenManager
    private var activeUserId: String? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        activeUserId = null
        tokenManager = mockk(relaxed = true)
        every { tokenManager.getUserId() } answers { activeUserId }
        mockkObject(TokenManager.Companion)
        every { TokenManager.getInstance(any()) } returns tokenManager
        context.getSharedPreferences("channel_publisher_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        unmockkObject(TokenManager.Companion)
        context.getSharedPreferences("channel_publisher_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `missing user id ignores writes and returns default settings`() {
        activeUserId = null
        ChannelPublisherPreferences.setSettings(
            context = context,
            chatId = "ch_1",
            settings = ChannelPublisherSettings(signMessages = true, includeCustomTitle = false),
        )
        assertEquals(ChannelPublisherSettings(), ChannelPublisherPreferences.getSettings(context, "ch_1"))
    }

    @Test
    fun `settings are isolated by account and chat id and default clears storage`() {
        activeUserId = "user-a"
        val customA1 = ChannelPublisherSettings(signMessages = true, includeCustomTitle = false)
        val customA2 = ChannelPublisherSettings(signMessages = true, includeCustomTitle = true)
        ChannelPublisherPreferences.setSettings(context, "ch_1", customA1)
        ChannelPublisherPreferences.setSettings(context, "ch_2", customA2)

        assertEquals(customA1, ChannelPublisherPreferences.getSettings(context, "ch_1"))
        assertEquals(customA2, ChannelPublisherPreferences.getSettings(context, "ch_2"))

        activeUserId = "user-b"
        assertEquals(ChannelPublisherSettings(), ChannelPublisherPreferences.getSettings(context, "ch_1"))

        activeUserId = "user-a"
        ChannelPublisherPreferences.setSettings(context, "ch_1", ChannelPublisherSettings())
        assertEquals(ChannelPublisherSettings(), ChannelPublisherPreferences.getSettings(context, "ch_1"))
        assertEquals(customA2, ChannelPublisherPreferences.getSettings(context, "ch_2"))
    }

    @Test
    fun `clearForUser removes only keys belonging to that user`() {
        activeUserId = "user-a"
        ChannelPublisherPreferences.setSettings(context, "ch_1", ChannelPublisherSettings(signMessages = true))
        ChannelPublisherPreferences.setSettings(context, "ch_2", ChannelPublisherSettings(signMessages = true))

        activeUserId = "user-b"
        ChannelPublisherPreferences.setSettings(context, "ch_1", ChannelPublisherSettings(signMessages = true, includeCustomTitle = false))

        ChannelPublisherPreferences.clearForUser(context, "user-a")

        activeUserId = "user-a"
        assertFalse(ChannelPublisherPreferences.getSettings(context, "ch_1").signMessages)
        assertFalse(ChannelPublisherPreferences.getSettings(context, "ch_2").signMessages)

        activeUserId = "user-b"
        val preserved = ChannelPublisherPreferences.getSettings(context, "ch_1")
        assertTrue(preserved.signMessages)
        assertFalse(preserved.includeCustomTitle)
    }

    @Test
    fun `legacy json migrates as dirty and synced default retains version`() = runTest {
        activeUserId = "user-a"
        context.getSharedPreferences("channel_publisher_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("u_6_user-a_c_ch_legacy", """{"signMessages":true,"includeCustomTitle":false}""")
            .commit()

        val migrated = ChannelPublisherPreferences.getSyncEntry(context, "ch_legacy")
        assertTrue(migrated.settings.signMessages)
        assertFalse(migrated.settings.includeCustomTitle)
        assertEquals(0L, migrated.syncedVersion)
        assertTrue(migrated.dirty)

        val changeEvent = launch(start = CoroutineStart.UNDISPATCHED) {
            val change = ChannelPublisherPreferences.changes.first()
            assertEquals("user-a", change.userId)
            assertEquals("ch_synced", change.channelId)
        }
        ChannelPublisherPreferences.setSyncEntry(
            context = context,
            chatId = "ch_synced",
            entry = ChannelPublisherSyncEntry(
                settings = ChannelPublisherSettings(signMessages = true, includeCustomTitle = true),
                syncedVersion = 2L,
                updatedAt = 200L,
                dirty = false,
            ),
        )
        changeEvent.join()

        ChannelPublisherPreferences.setSettings(context, "ch_synced", ChannelPublisherSettings())
        val resetEntry = ChannelPublisherPreferences.getSyncEntry(context, "ch_synced")
        assertEquals(ChannelPublisherSettings(), resetEntry.settings)
        assertEquals(2L, resetEntry.syncedVersion)
        assertTrue(resetEntry.dirty)

        activeUserId = "user-b"
        ChannelPublisherPreferences.setSyncEntry(
            context = context,
            chatId = "ch_synced",
            entry = ChannelPublisherSyncEntry(
                settings = ChannelPublisherSettings(signMessages = true, includeCustomTitle = false),
                syncedVersion = 4L,
                updatedAt = 400L,
                dirty = false,
            ),
            userId = "user-a",
        )
        assertEquals(ChannelPublisherSettings(), ChannelPublisherPreferences.getSettings(context, "ch_synced"))
        activeUserId = "user-a"
        assertEquals(4L, ChannelPublisherPreferences.getSyncEntry(context, "ch_synced").syncedVersion)
    }
}
