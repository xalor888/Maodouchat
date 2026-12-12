package com.maodouchat.ai.agent

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ai.AiToolAudit
import com.maodouchat.data.local.AppDatabase
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * AI 工具读审计：只读工具写一行元数据（会话 id / 工具名 / 条数），写工具不写；
 * 查询按账号与会话隔离。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AgentToolAuditTest {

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
    fun `read tool records chat tool time and result count`() = runTest {
        AgentToolAuditLog.record(
            database = database,
            ownerUserId = "u1",
            toolName = "get_chat_history",
            arguments = mapOf("chatId" to "c-1"),
            result = "m1\nm2\nm3",
        )

        val rows = AiToolAudit.recent(database, "u1")
        assertEquals(1, rows.size)
        assertEquals("get_chat_history", rows[0].toolName)
        assertEquals("c-1", rows[0].chatId)
        assertEquals(3, rows[0].resultCount)
        assertTrue(rows[0].createdAt > 0)
    }

    @Test
    fun `write tool and engine rewrite are not audited`() = runTest {
        AgentToolAuditLog.record(
            database = database,
            ownerUserId = "u1",
            toolName = "send_text_message",
            arguments = mapOf("chatId" to "c-1"),
            result = "queued",
        )
        AgentToolAuditLog.record(
            database = database,
            ownerUserId = "u1",
            toolName = "rewrite_text",
            arguments = emptyMap(),
            result = "rewritten",
        )

        assertTrue(AiToolAudit.recent(database, "u1").isEmpty())
    }

    @Test
    fun `query is isolated by owner and chat`() = runTest {
        AgentToolAuditLog.record(database, "u1", "get_chat", mapOf("chatId" to "c-1"), "row")
        AgentToolAuditLog.record(database, "u1", "get_chat", mapOf("chatId" to "c-2"), "row")
        AgentToolAuditLog.record(database, "u2", "get_chat", mapOf("chatId" to "c-1"), "row")

        assertEquals(2, AiToolAudit.recent(database, "u1").size)
        assertEquals(1, AiToolAudit.forChat(database, "u1", "c-1").size)
        assertEquals(1, AiToolAudit.recent(database, "u2").size)
    }

    @Test
    fun `audit table is pruned per owner`() = runTest {
        repeat(5) { index ->
            AgentToolAuditLog.record(database, "u1", "get_chat", mapOf("chatId" to "c-$index"), "row")
        }

        database.agentToolAuditDao().pruneOwner("u1", keep = 2)

        assertEquals(2, AiToolAudit.recent(database, "u1").size)
    }
}
