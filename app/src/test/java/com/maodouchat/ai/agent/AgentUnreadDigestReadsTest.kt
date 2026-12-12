package com.maodouchat.ai.agent

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.local.entity.ChatLockEntity
import com.maodouchat.data.local.entity.MessageEntity
import com.maodouchat.data.local.entity.UserEntity
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.AgentUnreadDigestPolicy
import com.maodouchat.domain.messaging.AgentToolNamePolicy
import com.maodouchat.security.ChatLockSession
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 未读摘要取数：只读可取会话、只算收到的未读、12k 预算截断并如实标记，
 * 且每个被读的会话都在 `agent_tool_audit` 留下「会话 / 条数」元数据（无正文）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AgentUnreadDigestReadsTest {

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

    private suspend fun seedUsers() {
        database.userDao().insertUsers(
            listOf(
                UserEntity(id = "u1", name = "Me"),
                UserEntity(id = "u2", name = "Alice"),
                UserEntity(id = "u3", name = "Bob"),
            )
        )
    }

    private suspend fun seedChats() {
        database.chatDao().insertChats(
            listOf(
                ChatEntity(
                    id = "c-open",
                    participantIds = "u1,u2",
                    unreadCount = 3,
                    lastMessageTime = 2_000,
                ),
                ChatEntity(
                    id = "c-secret",
                    chatType = "SECRET",
                    participantIds = "u1,u3",
                    unreadCount = 5,
                    lastMessageTime = 5_000,
                ),
                ChatEntity(
                    id = "c-locked",
                    participantIds = "u1,u3",
                    unreadCount = 2,
                    lastMessageTime = 4_000,
                ),
                ChatEntity(
                    id = "c-read",
                    participantIds = "u1,u2",
                    unreadCount = 0,
                    lastMessageTime = 3_000,
                ),
            )
        )
        database.chatLockDao().upsert(
            ChatLockEntity(chatId = "c-locked", pinHash = "h", salt = "s")
        )
    }

    private suspend fun insert(chatId: String, senderId: String, text: String, ts: Long) {
        database.messageDao().insertMessageIfAbsent(
            MessageEntity(
                id = "$chatId-$ts",
                chatId = chatId,
                senderId = senderId,
                content = text,
                timestamp = ts,
            )
        )
    }

    @Test
    fun `digest skips secret and locked chats and keeps only incoming unread`() = runTest {
        seedUsers()
        seedChats()
        insert("c-open", "u2", "hello", 1_000)
        insert("c-open", "u1", "my own reply", 1_100)
        insert("c-open", "u2", "can you review the budget?", 1_200)
        insert("c-open", "u2", "deadline is 18:00", 1_300)
        insert("c-secret", "u3", "SECRET-BODY", 5_000)
        insert("c-locked", "u3", "LOCKED-BODY", 4_000)

        val result = AgentUnreadDigestReads.collect(database, "u1")
        val digest = assertIs<AgentUnreadDigestReads.Result.Ready>(result).digest

        assertEquals(listOf("c-open"), digest.chats.map { it.chatId })
        assertEquals(3, digest.chats.single().includedMessages)
        assertEquals(3, digest.chats.single().unreadCount)
        assertEquals(3, digest.includedMessages)
        assertEquals(3, digest.totalUnread)
        assertFalse(digest.truncated)
        assertTrue(digest.contextMessages.any { it.sender.contains("Alice") && it.text.contains("budget") })
        assertTrue(digest.contextMessages.none { it.text.contains("my own reply") })
        assertTrue(digest.contextMessages.none { it.text.contains("SECRET-BODY") })
        assertTrue(digest.contextMessages.none { it.text.contains("LOCKED-BODY") })

        val audit = database.agentToolAuditDao().listRecent("u1", 20)
        assertEquals(1, audit.size)
        assertEquals(AgentToolNamePolicy.GET_CHAT_HISTORY, audit.single().toolName)
        assertEquals("c-open", audit.single().chatId)
        assertEquals(3, audit.single().resultCount)
        assertTrue(audit.none { it.chatId == "c-secret" || it.chatId == "c-locked" })
    }

    @Test
    fun `digest stops at the twelve thousand character budget and marks truncation`() = runTest {
        seedUsers()
        seedChats()
        database.chatDao().insertChats(
            listOf(
                ChatEntity(
                    id = "c-many",
                    participantIds = "u1,u3",
                    unreadCount = 100,
                    lastMessageTime = 9_000,
                )
            )
        )
        repeat(60) { index ->
            insert("c-many", "u3", "x".repeat(1_000), 10_000L + index)
        }

        val digest = assertIs<AgentUnreadDigestReads.Result.Ready>(
            AgentUnreadDigestReads.collect(database, "u1")
        ).digest

        assertTrue(digest.truncated)
        assertTrue(digest.includedMessages < 30)
        val chars = digest.contextMessages.sumOf { it.sender.length + it.text.length + 3 }
        assertTrue(
            chars <= AgentUnreadDigestPolicy.MAX_INPUT_CHARS,
            "digest 超出 12k 预算：$chars",
        )
        assertEquals(103, digest.totalUnread)
        assertEquals(digest.includedMessages, digest.chats.single().includedMessages)
        val audit = database.agentToolAuditDao().listRecent("u1", 20)
        assertEquals(digest.includedMessages, audit.single().resultCount)
    }

    @Test
    fun `no unread means an empty digest and no audit rows`() = runTest {
        seedUsers()
        database.chatDao().insertChats(
            listOf(ChatEntity(id = "c-read", participantIds = "u1,u2", unreadCount = 0))
        )

        val digest = assertIs<AgentUnreadDigestReads.Result.Ready>(
            AgentUnreadDigestReads.collect(database, "u1")
        ).digest

        assertTrue(digest.chats.isEmpty())
        assertTrue(digest.contextMessages.isEmpty())
        assertEquals(0, digest.totalUnread)
        assertFalse(digest.truncated)
        assertTrue(database.agentToolAuditDao().listRecent("u1", 20).isEmpty())
    }

    @Test
    fun `unread media without text is not reported as an empty inbox`() = runTest {
        seedUsers()
        database.chatDao().insertChats(
            listOf(ChatEntity(id = "c-media", participantIds = "u1,u2", unreadCount = 2))
        )
        database.messageDao().insertMessageIfAbsent(
            MessageEntity(
                id = "m-img",
                chatId = "c-media",
                senderId = "u2",
                content = "",
                type = MessageType.IMAGE.name,
                timestamp = 1_000,
            )
        )

        val digest = assertIs<AgentUnreadDigestReads.Result.Ready>(
            AgentUnreadDigestReads.collect(database, "u1")
        ).digest

        assertTrue(digest.chats.isEmpty())
        assertTrue(digest.contextMessages.isEmpty())
        assertEquals(2, digest.totalUnread)
        assertTrue(database.agentToolAuditDao().listRecent("u1", 20).isEmpty())
    }

    @Test
    fun `unreadable scope facts fail closed instead of returning an empty digest`() = runTest {
        database.openHelper.writableDatabase.execSQL("DROP TABLE chat_locks")

        assertIs<AgentUnreadDigestReads.Result.Unavailable>(
            AgentUnreadDigestReads.collect(database, "u1")
        )
        assertTrue(database.agentToolAuditDao().listRecent("u1", 20).isEmpty())
    }
}
