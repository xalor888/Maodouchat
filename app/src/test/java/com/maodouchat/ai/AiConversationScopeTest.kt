package com.maodouchat.ai

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 画像与周报的读取范围：密聊会话不参与——既不落本地缓存，也不把摘要发到模型接口。
 * 注释里一直这么写，但 build/generate 之前没有真正过门。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AiConversationScopeTest {

    private lateinit var database: AppDatabase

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
    fun `conversation profile refuses a secret chat`() = runTest {
        database.chatDao().insertChats(
            listOf(ChatEntity(id = "c-secret", chatType = "SECRET", participantIds = "u1,u2"))
        )
        val profile = AiProfileBuild.build(
            ApplicationProvider.getApplicationContext(),
            database,
            "c-secret",
        )
        assertEquals(0, profile.local.messageCount)
        assertNull(profile.narrative)
    }

    @Test
    fun `weekly report refuses a secret chat`() = runTest {
        database.chatDao().insertChats(
            listOf(ChatEntity(id = "c-secret", chatType = "SECRET", participantIds = "u1,u2"))
        )
        assertNull(
            AiWeeklyReportGeneration.generate(
                ApplicationProvider.getApplicationContext(),
                database,
                "c-secret",
            )
        )
    }
}
