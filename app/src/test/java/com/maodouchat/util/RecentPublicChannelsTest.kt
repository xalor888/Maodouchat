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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RecentPublicChannelsTest {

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
        context.getSharedPreferences("recent_public_channels_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        unmockkObject(TokenManager.Companion)
        context.getSharedPreferences("recent_public_channels_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `missing user id ignores writes and returns empty`() {
        activeUserId = null
        assertTrue(RecentPublicChannels.push(context, "maodou_news").isEmpty())
        assertTrue(RecentPublicChannels.load(context).isEmpty())
    }

    @Test
    fun `history is isolated by account deduplicated and clearable`() {
        activeUserId = "user-a"
        RecentPublicChannels.push(context, "@Maodou_News")
        RecentPublicChannels.push(context, "dev_updates")
        RecentPublicChannels.push(context, "maodou_news")

        assertEquals(listOf("maodou_news", "dev_updates"), RecentPublicChannels.load(context))

        activeUserId = "user-b"
        assertTrue(RecentPublicChannels.load(context).isEmpty())
        RecentPublicChannels.push(context, "ops_feed")
        assertEquals(listOf("ops_feed"), RecentPublicChannels.load(context))

        activeUserId = "user-a"
        assertEquals(listOf("maodou_news", "dev_updates"), RecentPublicChannels.load(context))
        RecentPublicChannels.clear(context)
        assertTrue(RecentPublicChannels.load(context).isEmpty())
    }
}
