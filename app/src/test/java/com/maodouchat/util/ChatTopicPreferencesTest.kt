package com.maodouchat.util

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.domain.conversation.ChatTopic
import com.maodouchat.domain.conversation.ChatTopicStoreData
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
class ChatTopicPreferencesTest {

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
        context.getSharedPreferences("chat_topic_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        unmockkObject(TokenManager.Companion)
        context.getSharedPreferences("chat_topic_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `unauthenticated or blank chat id reads empty and ignores writes`() {
        val sample = ChatTopicStoreData(topics = listOf(ChatTopic(id = "t1", title = "Plan")))
        ChatTopicPreferences.save(context, "chat-1", sample)
        assertTrue(ChatTopicPreferences.load(context, "chat-1").isEmpty)

        activeUserId = "user-a"
        ChatTopicPreferences.save(context, "   ", sample)
        assertTrue(ChatTopicPreferences.load(context, "   ").isEmpty)
    }

    @Test
    fun `topics are isolated across accounts, chats, and underscore colliding ids`() {
        val dataA1 = ChatTopicStoreData(
            topics = listOf(ChatTopic(id = "t1", title = "Alpha", updatedAtMs = 1L)),
            messageTopicIds = mapOf("m1" to "t1"),
        )
        val dataA2 = ChatTopicStoreData(
            topics = listOf(ChatTopic(id = "t2", title = "Beta", updatedAtMs = 2L)),
        )
        val dataB = ChatTopicStoreData(
            topics = listOf(ChatTopic(id = "t3", title = "Gamma", updatedAtMs = 3L)),
        )

        activeUserId = "u"
        ChatTopicPreferences.save(context, "c_1", dataA1)
        ChatTopicPreferences.save(context, "other", dataA2)

        activeUserId = "1_u"
        ChatTopicPreferences.save(context, "c", dataB)
        assertEquals(dataB, ChatTopicPreferences.load(context, "c"))
        assertTrue(ChatTopicPreferences.load(context, "c_1").isEmpty)

        activeUserId = "u"
        assertEquals(dataA1, ChatTopicPreferences.load(context, "c_1"))
        assertEquals(dataA2, ChatTopicPreferences.load(context, "other"))

        ChatTopicPreferences.clearForUser(context, "u")
        assertTrue(ChatTopicPreferences.load(context, "c_1").isEmpty)
        assertTrue(ChatTopicPreferences.load(context, "other").isEmpty)

        activeUserId = "1_u"
        assertEquals(dataB, ChatTopicPreferences.load(context, "c"))
    }

    @Test
    fun `saving empty data removes persisted entry`() {
        activeUserId = "user-a"
        ChatTopicPreferences.save(
            context,
            "chat-1",
            ChatTopicStoreData(topics = listOf(ChatTopic(id = "t1", title = "Alpha"))),
        )
        ChatTopicPreferences.save(context, "chat-1", ChatTopicStoreData())
        assertTrue(ChatTopicPreferences.load(context, "chat-1").isEmpty)
        assertTrue(
            context.getSharedPreferences("chat_topic_prefs", Context.MODE_PRIVATE).all.isEmpty(),
        )
    }
}
