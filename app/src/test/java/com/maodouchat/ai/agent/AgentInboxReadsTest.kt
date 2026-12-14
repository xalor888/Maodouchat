package com.maodouchat.ai.agent

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.MessageType
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.local.entity.MessageEntity
import com.maodouchat.data.local.entity.UserEntity
import com.maodouchat.domain.messaging.AgentInboxExtractPolicy
import com.maodouchat.domain.messaging.AgentUnreadDigestPolicy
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
 * 共享取数：密聊 / 锁屏会话排除、只取收到的文本、12k 预算与读审计。
 * 提取清单额外计入编号与发送时间开销，因此带 overhead 时覆盖条数更少但提示词不超预算。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AgentInboxReadsTest {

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
    fun `shared reads exclude secret chats and only return incoming text`() = runTest {
        database.userDao().insertUsers(
            listOf(
                UserEntity(id = "u1", name = "Me"),
                UserEntity(id = "u2", name = "Alice"),
            )
        )
        database.chatDao().insertChats(
            listOf(
                ChatEntity(id = "c-open", participantIds = "u1,u2", unreadCount = 2, lastMessageTime = 2_000),
                ChatEntity(id = "c-secret", chatType = "SECRET", participantIds = "u1,u2", unreadCount = 5),
            )
        )
        database.messageDao().insertMessageIfAbsent(
            MessageEntity(id = "m1", chatId = "c-open", senderId = "u2", content = "在吗", timestamp = 1_000)
        )
        database.messageDao().insertMessageIfAbsent(
            MessageEntity(id = "m2", chatId = "c-open", senderId = "u1", content = "在", timestamp = 1_100)
        )
        database.messageDao().insertMessageIfAbsent(
            MessageEntity(id = "m3", chatId = "c-secret", senderId = "u2", content = "SECRET", timestamp = 2_000)
        )
        database.messageDao().insertMessageIfAbsent(
            MessageEntity(id = "m4", chatId = "c-open", senderId = "u2", content = "", type = MessageType.IMAGE.name, timestamp = 1_200)
        )

        val snapshot = assertIs<AgentInboxReads.Result.Ready>(
            AgentInboxReads.collect(database, "u1")
        ).snapshot

        assertEquals(listOf("在吗"), snapshot.lines.map { it.text })
        assertEquals(2, snapshot.totalUnread)
        assertEquals(1, snapshot.includedMessages)
        assertTrue(snapshot.truncated)
        assertEquals(1, database.agentToolAuditDao().listRecent("u1", 10).size)
        assertTrue(database.agentToolAuditDao().listRecent("u1", 10).none { it.chatId == "c-secret" })
    }

    @Test
    fun `line overhead is counted in the shared budget`() = runTest {
        database.userDao().insertUsers(listOf(UserEntity(id = "u1", name = "Me")))
        database.chatDao().insertChats(
            listOf(ChatEntity(id = "c-many", participantIds = "u1,u2", unreadCount = 100, lastMessageTime = 9_000))
        )
        repeat(60) { index ->
            database.messageDao().insertMessageIfAbsent(
                MessageEntity(
                    id = "m-$index",
                    chatId = "c-many",
                    senderId = "u2",
                    content = "x".repeat(1_000),
                    timestamp = 10_000L + index,
                )
            )
        }

        val snapshot = assertIs<AgentInboxReads.Result.Ready>(
            AgentInboxReads.collect(database, "u1", AgentInboxExtractPolicy.LINE_OVERHEAD_CHARS)
        ).snapshot

        val transcript = snapshot.lines.mapIndexed { index, line ->
            AgentInboxExtractPolicy.sourceLine(
                index + 1,
                line.chatTitle,
                line.sender,
                line.text,
                line.sentAtMillis,
            )
        }.joinToString("\n")
        assertTrue(
            transcript.length <= AgentUnreadDigestPolicy.MAX_INPUT_CHARS,
            "transcript 超预算：${transcript.length}",
        )
        assertTrue(snapshot.truncated)
        assertFalse(snapshot.lines.isEmpty())
        assertEquals(
            snapshot.includedMessages,
            database.agentToolAuditDao().listRecent("u1", 10).single().resultCount,
        )
    }
}
