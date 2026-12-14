package com.maodouchat.data.repository

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.local.entity.MessageEntity
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class LocalMessageStoreOlderMessagesTest {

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

    @Test
    fun `older page is returned in ascending timeline order`() = runTest {
        database.chatDao().insertChats(listOf(ChatEntity(id = CHAT_ID)))
        database.messageDao().insertMessages(
            listOf(
                message("m1", timestamp = 100L),
                message("m2", timestamp = 200L),
                message("m3", timestamp = 200L),
                message("m4", timestamp = 300L),
                message("m5", timestamp = 400L),
            ),
        )

        val page = LocalMessageStore(database.messageDao())
            .getOlderMessages(CHAT_ID, throughTimestamp = 300L, throughMessageId = "m4", limit = 2)

        assertEquals(listOf("m2", "m3"), page.map { it.id })
    }

    @Test
    fun `cursor id breaks timestamp ties without skipping messages`() = runTest {
        database.chatDao().insertChats(listOf(ChatEntity(id = CHAT_ID)))
        database.messageDao().insertMessages(
            listOf(
                message("m1", timestamp = 100L),
                message("m2", timestamp = 200L),
                message("m3", timestamp = 200L),
                message("m4", timestamp = 300L),
            ),
        )

        val page = LocalMessageStore(database.messageDao())
            .getOlderMessages(CHAT_ID, throughTimestamp = 200L, throughMessageId = "m3", limit = 5)

        assertEquals(listOf("m1", "m2"), page.map { it.id })
    }

    private fun message(id: String, timestamp: Long) = MessageEntity(
        id = id,
        chatId = CHAT_ID,
        senderId = "u1",
        content = id,
        timestamp = timestamp,
    )

    private companion object {
        const val CHAT_ID = "c1"
    }
}
