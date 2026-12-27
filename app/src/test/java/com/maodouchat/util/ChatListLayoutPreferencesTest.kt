package com.maodouchat.util

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.domain.conversation.ChatListLayoutMode
import com.maodouchat.network.TokenManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChatListLayoutPreferencesTest {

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
        context.getSharedPreferences("chat_list_layout_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        unmockkObject(TokenManager.Companion)
        context.getSharedPreferences("chat_list_layout_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `missing user id falls back to two-line default`() {
        activeUserId = null
        assertEquals(ChatListLayoutMode.TWO_LINE, ChatListLayoutPreferences.getLayoutMode(context))
    }

    @Test
    fun `setLayoutMode persists per user and updates state flow immediately`() {
        activeUserId = "user-a"
        assertEquals(ChatListLayoutMode.TWO_LINE, ChatListLayoutPreferences.getLayoutMode(context))

        ChatListLayoutPreferences.setLayoutMode(context, ChatListLayoutMode.THREE_LINE)
        assertEquals(ChatListLayoutMode.THREE_LINE, ChatListLayoutPreferences.layoutMode.value)
        assertEquals(ChatListLayoutMode.THREE_LINE, ChatListLayoutPreferences.getLayoutMode(context))

        activeUserId = "user-b"
        assertEquals(ChatListLayoutMode.TWO_LINE, ChatListLayoutPreferences.getLayoutMode(context))
    }
}
