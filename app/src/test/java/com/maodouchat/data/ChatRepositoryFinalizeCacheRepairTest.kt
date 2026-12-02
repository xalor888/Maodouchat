package com.maodouchat.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.User
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.repository.ChatRepository
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** A stale group cache must be repairable from the authoritative finalize snapshot. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChatRepositoryFinalizeCacheRepairTest {

    private lateinit var database: AppDatabase
    private lateinit var repository: ChatRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
        ).build()
        repository = ChatRepository(database.chatDao(), database.userDao())
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `cache refresh replaces stale group participant ids`() = runTest {
        database.chatDao().insertChats(
            listOf(
                ChatEntity(
                    id = CHAT_ID,
                    isGroup = true,
                    chatType = "GROUP",
                    participantIds = PEER,
                )
            )
        )

        val stale = repository.getChatById(CHAT_ID)
        assertEquals(listOf(PEER), stale?.participants?.map { it.id })

        repository.cacheChats(
            listOf(
                Chat(
                    id = CHAT_ID,
                    participants = listOf(User(id = OWNER, name = ""), User(id = PEER, name = "")),
                    isGroup = true,
                    chatType = "GROUP",
                )
            )
        )

        val repaired = repository.getChatById(CHAT_ID)
        val participantIds = repaired?.participants?.map { it.id }
        assertTrue(participantIds?.contains(OWNER) == true)
        assertEquals(listOf(OWNER, PEER), participantIds)
    }

    private companion object {
        const val CHAT_ID = "c_group"
        const val OWNER = "u_owner"
        const val PEER = "u_peer"
    }
}
