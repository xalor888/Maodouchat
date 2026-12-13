package com.maodouchat.ai

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.local.entity.ChatLockEntity
import com.maodouchat.data.local.entity.MessageEntity
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 归档建议会跨会话读取消息并落 AI 画像库；PIN 锁会话和密聊必须在取数前就被排除，
 * 不能因为「结果只在本地」就绕开解锁边界。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AiArchiveScopeTest {

    private lateinit var database: AppDatabase
    private val old = System.currentTimeMillis() - 70L * 24 * 60 * 60 * 1000

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
        ).build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `archive suggestions skip locked and secret chats`() = runTest {
        database.chatDao().insertChats(
            listOf(
                ChatEntity(id = "c-open", participantIds = "u1,u2", lastMessageTime = old),
                ChatEntity(id = "c-locked", participantIds = "u1,u3", lastMessageTime = old),
                ChatEntity(id = "c-secret", chatType = "SECRET", participantIds = "u1,u4", lastMessageTime = old),
            )
        )
        database.chatLockDao().upsert(ChatLockEntity(chatId = "c-locked", pinHash = "h", salt = "s"))
        database.messageDao().insertMessages(
            listOf("c-open", "c-locked", "c-secret").mapIndexed { index, chatId ->
                MessageEntity(
                    id = "m-$index",
                    chatId = chatId,
                    senderId = "u2",
                    content = "已结束",
                    timestamp = old,
                )
            }
        )

        val suggestions = AiArchiveScoring.compute(
            ApplicationProvider.getApplicationContext(),
            database,
        )

        assertEquals(listOf("c-open"), suggestions.map { it.chatId })
        assertTrue(suggestions.none { it.chatId == "c-locked" })
        assertTrue(suggestions.none { it.chatId == "c-secret" })
    }
}
