package com.maodouchat.data.repository

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.MessageMeta
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.local.entity.MessageEntity
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class LocalMessageStoreReplyThreadTest {

    private lateinit var database: AppDatabase

    @BeforeTest
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
        ).build()
    }

    @AfterTest
    fun tearDown() {
        database.close()
    }

    private fun message(
        id: String,
        timestamp: Long,
        replyToId: String? = null,
        metaJson: String = if (replyToId == null) "" else "{\"replyToId\":\"$replyToId\"}",
    ) = MessageEntity(
        id = id,
        chatId = CHAT_ID,
        senderId = "u2",
        content = id,
        timestamp = timestamp,
        metaJson = metaJson,
        replyToId = replyToId,
    )

    @Test
    fun `reply counts tallies direct replies in one group by query`() = runTest {
        database.chatDao().insertChats(listOf(ChatEntity(id = CHAT_ID)))
        database.messageDao().insertMessages(
            listOf(
                message("root", 100L),
                message("r1", 200L, replyToId = "root"),
                message("r2", 300L, replyToId = "root"),
                message("other", 400L),
            ),
        )
        val store = LocalMessageStore(database.messageDao())
        val counts = store.getReplyCounts(CHAT_ID, listOf("root", "other"))
        assertEquals(mapOf("root" to 2), counts)
        assertTrue("other" !in counts)
    }

    @Test
    fun `reply counts is empty for empty root ids`() = runTest {
        database.chatDao().insertChats(listOf(ChatEntity(id = CHAT_ID)))
        val store = LocalMessageStore(database.messageDao())
        assertEquals(emptyMap<String, Int>(), store.getReplyCounts(CHAT_ID, emptyList()))
    }

    @Test
    fun `thread messages returns root and all descendants in time order`() = runTest {
        database.chatDao().insertChats(listOf(ChatEntity(id = CHAT_ID)))
        database.messageDao().insertMessages(
            listOf(
                message("root", 100L),
                message("r1", 300L, replyToId = "root"),
                message("r2", 200L, replyToId = "root"),
                message("nested", 400L, replyToId = "r1"),
                message("unrelated", 500L),
            ),
        )
        val store = LocalMessageStore(database.messageDao())
        val thread = store.getThreadMessages(CHAT_ID, "root")
        assertEquals(listOf("root", "r2", "r1", "nested"), thread.map { it.id })
    }

    @Test
    fun `thread messages still returns descendants when root row is deleted`() = runTest {
        database.chatDao().insertChats(listOf(ChatEntity(id = CHAT_ID)))
        database.messageDao().insertMessages(
            listOf(
                message("r1", 200L, replyToId = "deleted-root"),
                message("nested", 300L, replyToId = "r1"),
            ),
        )
        val store = LocalMessageStore(database.messageDao())
        val thread = store.getThreadMessages(CHAT_ID, "deleted-root")
        assertEquals(listOf("r1", "nested"), thread.map { it.id })
    }

    private companion object {
        const val CHAT_ID = "c_reply_thread"
    }
}
