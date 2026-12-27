package com.maodouchat.util

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.network.TokenManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChannelUsernamePreferencesTest {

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
        context.getSharedPreferences("channel_username_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        unmockkObject(TokenManager.Companion)
        context.getSharedPreferences("channel_username_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `missing user id ignores writes and reads null`() {
        activeUserId = null
        ChannelUsernamePreferences.setUsername(context, "ch_1", "maodou_news")
        assertNull(ChannelUsernamePreferences.getUsername(context, "ch_1"))
    }

    @Test
    fun `username cache is isolated by account and chat id and clears on null`() {
        activeUserId = "user-a"
        ChannelUsernamePreferences.setUsername(context, "ch_1", " @Maodou_News ")
        ChannelUsernamePreferences.setUsername(context, "ch_2", "dev_updates")

        assertEquals("maodou_news", ChannelUsernamePreferences.getUsername(context, "ch_1"))
        assertEquals("dev_updates", ChannelUsernamePreferences.getUsername(context, "ch_2"))

        activeUserId = "user-b"
        assertNull(ChannelUsernamePreferences.getUsername(context, "ch_1"))

        activeUserId = "user-a"
        ChannelUsernamePreferences.setUsername(context, "ch_1", null)
        assertNull(ChannelUsernamePreferences.getUsername(context, "ch_1"))
        assertEquals("dev_updates", ChannelUsernamePreferences.getUsername(context, "ch_2"))
    }

    @Test
    fun `length prefixed key avoids underscore collisions`() {
        activeUserId = "b"
        ChannelUsernamePreferences.setUsername(context, "ch_a", "alpha")

        activeUserId = "a_b"
        assertNull(ChannelUsernamePreferences.getUsername(context, "ch"))
    }
}
