package com.maodouchat.ai

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.local.entity.ChatLockEntity
import com.maodouchat.domain.conversation.ArchiveSuggestion
import com.maodouchat.domain.messaging.AgentReadableScope
import com.maodouchat.security.ChatLockSession
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 缓存读也必须过可取会话总闸：画像/周报/分类缓存与归档建议列表都是正文派生数据，
 * 会话加锁或转密聊之后不能再从缓存读出来；事实取不到时同样 fail-closed。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AiCacheScopeTest {

    private lateinit var database: AppDatabase
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before
    fun setUp() {
        ChatLockSession.clearAll()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    }

    @After
    fun tearDown() {
        ChatLockSession.clearAll()
        database.close()
    }

    private suspend fun seedChats() {
        database.chatDao().insertChats(
            listOf(
                ChatEntity(id = "c-open", participantIds = "u1,u2"),
                ChatEntity(id = "c-locked", participantIds = "u1,u3"),
                ChatEntity(id = "c-secret", chatType = "SECRET", participantIds = "u1,u4"),
            )
        )
        database.chatLockDao().upsert(ChatLockEntity(chatId = "c-locked", pinHash = "h", salt = "s"))
    }

    @Test
    fun `cached profile is hidden for locked and secret chats`() = runTest {
        seedChats()

        assertNull(AiConversationProfile.cached(context, database, "c-locked"))
        assertNull(AiConversationProfile.cached(context, database, "c-secret"))
    }

    @Test
    fun `cached weekly report history is hidden for locked and secret chats`() = runTest {
        seedChats()

        assertTrue(AiWeeklyReport.history(context, database, "c-locked").isEmpty())
        assertTrue(AiWeeklyReport.history(context, database, "c-secret").isEmpty())
    }

    @Test
    fun `cached classification is hidden for locked and secret chats`() = runTest {
        seedChats()

        assertTrue(AiMessageClassifier.cached(context, database, "c-locked").isEmpty())
        assertTrue(AiMessageClassifier.cached(context, database, "c-secret").isEmpty())
    }

    @Test
    fun `archive cached rows are filtered by readable scope`() {
        val scope = AgentReadableScope.fromFacts(
            secretChatIds = setOf("c-secret"),
            lockedChatIds = setOf("c-locked"),
            unlockChecker = { false },
            secretPeerIds = emptySet(),
        )
        val rows = listOf(
            ArchiveSuggestion("c-open", 90, "idle"),
            ArchiveSuggestion("c-locked", 95, "idle"),
            ArchiveSuggestion("c-secret", 99, "idle"),
        )

        assertEquals(
            listOf("c-open"),
            AiArchiveSuggestion.filterReadable(rows, scope).map { it.chatId },
        )
    }

    @Test
    fun `lock facts unavailable denies every cache`() = runTest {
        seedChats()
        database.openHelper.writableDatabase.execSQL("DROP TABLE chat_locks")

        assertNull(AiConversationProfile.cached(context, database, "c-open"))
        assertTrue(AiWeeklyReport.history(context, database, "c-open").isEmpty())
        assertTrue(AiMessageClassifier.cached(context, database, "c-open").isEmpty())
    }
}
