package com.maodouchat.ai.agent

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.local.entity.ChatLockEntity
import com.maodouchat.security.ChatLockSession
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 总闸接线测试：真实 Room，验证「可取会话集合」把密聊、未解锁 PIN 与会话解锁区分开，
 * 并在事实取不到时 fail-closed。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AgentReadableScopesTest {

    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        ChatLockSession.clearAll()
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
        ).build()
    }

    @After
    fun tearDown() {
        ChatLockSession.clearAll()
        database.close()
    }

    @Test
    fun `snapshot hides secret locked and unreadable chats`() = runTest {
        database.chatDao().insertChats(
            listOf(
                ChatEntity(id = "c-open", participantIds = "u1,u2"),
                ChatEntity(id = "c-secret", chatType = "SECRET", participantIds = "u2,u3"),
                ChatEntity(id = "c-locked", participantIds = "u1,u4"),
                ChatEntity(id = "c-unlocked", participantIds = "u1,u5"),
            )
        )
        database.chatLockDao().upsert(ChatLockEntity(chatId = "c-locked", pinHash = "h", salt = "s"))
        database.chatLockDao().upsert(ChatLockEntity(chatId = "c-unlocked", pinHash = "h", salt = "s"))
        ChatLockSession.markUnlocked("c-unlocked")

        val snapshot = AgentReadableScopes.snapshot(database)

        assertEquals(listOf("c-open", "c-unlocked"), snapshot.chats.map { it.id }.sorted())
        assertTrue(snapshot.scope.blocksChat("c-secret"))
        assertTrue(snapshot.scope.blocksChat("c-locked"))
        assertFalse(snapshot.scope.blocksChat("c-unlocked"))
        assertTrue(snapshot.scope.blocksPeer("u3"))
        assertFalse(snapshot.scope.blocksPeer("u4"))
    }

    @Test
    fun `dao failure denies everything instead of failing open`() = runTest {
        // 造一个真实 DAO 异常（表被删），排除 Room 关闭触发的协程取消：
        // 取消是调用方自己的取消，不能吞；这里要证明的是「查询失败 → 全部不可读」。
        database.openHelper.writableDatabase.execSQL("DROP TABLE chat_locks")

        val scope = AgentReadableScopes.forDatabase(database)

        assertTrue(scope.degraded)
        assertTrue(scope.blocksChat("c-open"))
        assertTrue(scope.blocksPeer("u1"))
    }
}
