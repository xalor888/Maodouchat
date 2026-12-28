package com.maodouchat.util

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.domain.conversation.ChatFolderRule
import com.maodouchat.domain.conversation.ChatFolderRuleSyncEntry
import com.maodouchat.domain.conversation.FolderMutedFilter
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
class ChatFolderRulePreferencesTest {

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
        context.getSharedPreferences("chat_folder_rule_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        unmockkObject(TokenManager.Companion)
        context.getSharedPreferences("chat_folder_rule_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `missing user id ignores writes and reads empty map`() {
        activeUserId = null
        ChatFolderRulePreferences.setRules(context, mapOf("f1" to ChatFolderRule(includeGroups = true)))
        assertTrue(ChatFolderRulePreferences.getRules(context).isEmpty())
    }

    @Test
    fun `rules are isolated per user and clearForUser only removes target account`() {
        val workRule = ChatFolderRule(
            includeGroups = true,
            includeChannels = true,
            unreadOnly = true,
            mutedFilter = FolderMutedFilter.EXCLUDE_MUTED,
            keyword = "Alpha",
            excludedChatIds = setOf("c1"),
        )
        activeUserId = "user-a"
        ChatFolderRulePreferences.setRules(context, mapOf("work" to workRule))
        assertEquals(mapOf("work" to workRule), ChatFolderRulePreferences.getRules(context))

        activeUserId = "user-b"
        val directRule = ChatFolderRule(includeDirect = true)
        ChatFolderRulePreferences.setRules(context, mapOf("friends" to directRule))
        assertEquals(mapOf("friends" to directRule), ChatFolderRulePreferences.getRules(context))

        ChatFolderRulePreferences.clearForUser(context, "user-a")
        assertEquals(mapOf("friends" to directRule), ChatFolderRulePreferences.getRules(context))

        activeUserId = "user-a"
        assertTrue(ChatFolderRulePreferences.getRules(context).isEmpty())
    }

    @Test
    fun `setting empty rules removes persisted payload`() {
        activeUserId = "user-a"
        ChatFolderRulePreferences.setRules(context, mapOf("f1" to ChatFolderRule(includeDirect = true)))
        ChatFolderRulePreferences.setRules(context, emptyMap())
        assertTrue(ChatFolderRulePreferences.getRules(context).isEmpty())
    }

    @Test
    fun `sync meta is isolated per user and cleared by clearForUser or empty map`() {
        val metaA = mapOf(
            "work" to ChatFolderRuleSyncEntry(
                updatedAt = 120L,
                dirty = true,
                baseRule = ChatFolderRule(includeGroups = true),
                baseUpdatedAt = 100L,
                hasBase = true,
            ),
        )
        val metaB = mapOf(
            "friends" to ChatFolderRuleSyncEntry(
                updatedAt = 50L,
                dirty = false,
                baseRule = null,
                baseUpdatedAt = 50L,
                hasBase = true,
            ),
        )
        activeUserId = "user-a"
        ChatFolderRulePreferences.setSyncMeta(context, metaA)
        assertEquals(metaA, ChatFolderRulePreferences.getSyncMeta(context))

        activeUserId = "user-b"
        ChatFolderRulePreferences.setSyncMeta(context, metaB)
        assertEquals(metaB, ChatFolderRulePreferences.getSyncMeta(context))

        ChatFolderRulePreferences.clearForUser(context, "user-a")
        assertEquals(metaB, ChatFolderRulePreferences.getSyncMeta(context))

        activeUserId = "user-a"
        assertTrue(ChatFolderRulePreferences.getSyncMeta(context).isEmpty())

        activeUserId = "user-b"
        ChatFolderRulePreferences.setSyncMeta(context, emptyMap())
        assertTrue(ChatFolderRulePreferences.getSyncMeta(context).isEmpty())
    }
}
