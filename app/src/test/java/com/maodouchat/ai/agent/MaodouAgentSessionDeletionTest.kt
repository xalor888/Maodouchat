package com.maodouchat.ai.agent

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.BallState
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.AgentSessionEntity
import com.maodouchat.data.local.entity.AgentToolAuditEntity
import com.maodouchat.data.local.entity.encodeAgentMessages
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentSession
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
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
 * AI 会话删除的彻底性：会话行（消息 + 工具回执）与同会话审计同一事务删除，
 * 其他会话不受影响；删完在 Room 全表与文件目录里都搜不到该会话的正文。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MaodouAgentSessionDeletionTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var database: AppDatabase

    private val secretBody = "只在这个 AI 会话里说过的句子"
    private val toolReceipt = "已发送给 2 位成员"

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        MaodouAgentService.sessions.clear()
        MaodouAgentService.messages.clear()
        MaodouAgentService.currentSessionId.value = null
        MaodouAgentService.ballState.value = BallState.IDLE
    }

    @After
    fun tearDown() {
        database.close()
        MaodouAgentService.sessions.clear()
        MaodouAgentService.messages.clear()
        MaodouAgentService.currentSessionId.value = null
        MaodouAgentService.ballState.value = BallState.IDLE
    }

    @Test
    fun `purge removes session messages tool receipts and its audit rows`() = runTest {
        database.agentSessionDao().upsertAllBlocking(
            listOf(
                AgentSessionEntity(
                    ownerUserId = "u1",
                    id = "s1",
                    title = "要删的会话",
                    createdAt = 1L,
                    messagesJson = encodeAgentMessages(
                        listOf(
                            AgentChatMessage(role = "user", content = secretBody),
                            AgentChatMessage(
                                role = "tool",
                                content = toolReceipt,
                                toolCallId = "call-1",
                                toolName = "send_text_message"
                            ),
                        )
                    ),
                    sortOrder = 0,
                ),
                AgentSessionEntity(
                    ownerUserId = "u1",
                    id = "s2",
                    title = "保留的会话",
                    createdAt = 2L,
                    messagesJson = encodeAgentMessages(
                        listOf(AgentChatMessage(role = "user", content = "另一个会话"))
                    ),
                    sortOrder = 1,
                ),
            )
        )
        database.agentToolAuditDao().insert(
            AgentToolAuditEntity(
                ownerUserId = "u1",
                toolName = "get_chat_history",
                chatId = "c-1",
                sessionId = "s1",
                resultCount = 2,
                createdAt = 10L,
            )
        )
        database.agentToolAuditDao().insert(
            AgentToolAuditEntity(
                ownerUserId = "u1",
                toolName = "get_chat",
                chatId = "c-2",
                sessionId = "s2",
                resultCount = 1,
                createdAt = 11L,
            )
        )

        assertTrue(LocalAiSessionStorage.purgeSessionRows(database, "u1", "s1"))

        assertEquals(listOf("s2"), database.agentSessionDao().sessionsForOwnerBlocking("u1").map { it.id })
        val audits = database.agentToolAuditDao().listRecent("u1", 10)
        assertEquals(listOf("s2"), audits.map { it.sessionId })
        assertNoResidue(secretBody)
        assertNoResidue(toolReceipt)
    }

    @Test
    fun `delete current session switches to the last survivor and clears audit`() {
        mockkObject(LocalAiProviderStore)
        every { LocalAiProviderStore.deleteSession(any(), any()) } returns true
        every { LocalAiProviderStore.saveSessions(any(), any()) } returns Unit
        try {
            MaodouAgentService.sessions.addAll(listOf(session("a"), session("b")))
            MaodouAgentService.switchSession(context, "b")

            assertTrue(MaodouAgentSessionDeletion.deleteSession(context, "b"))

            assertEquals(listOf("a"), MaodouAgentService.sessions.map { it.id })
            assertEquals("a", MaodouAgentService.currentSessionId.value)
            assertEquals(listOf("a"), MaodouAgentService.messages.map { it.content })
            verify(exactly = 1) { LocalAiProviderStore.deleteSession(any(), "b") }
        } finally {
            unmockkObject(LocalAiProviderStore)
        }
    }

    @Test
    fun `delete is refused while running or waiting approval`() {
        mockkObject(LocalAiProviderStore)
        every { LocalAiProviderStore.deleteSession(any(), any()) } returns true
        try {
            MaodouAgentService.sessions.add(session("a"))
            MaodouAgentService.ballState.value = BallState.PENDING_APPROVAL

            assertFalse(MaodouAgentSessionDeletion.deleteSession(context, "a"))
            assertEquals(1, MaodouAgentService.sessions.size)
            verify(exactly = 0) { LocalAiProviderStore.deleteSession(any(), any()) }
        } finally {
            unmockkObject(LocalAiProviderStore)
        }
    }

    private fun session(id: String) = AgentSession(
        id = id,
        title = "title-$id",
        createdAt = 1L,
        messages = listOf(AgentChatMessage(role = "user", content = id)),
    )

    private fun assertNoResidue(text: String) {
        val tables = mutableListOf<String>()
        database.openHelper.readableDatabase
            .query("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'")
            .use { cursor ->
                while (cursor.moveToNext()) tables += cursor.getString(0)
            }
        tables.forEach { table ->
            database.openHelper.readableDatabase.query("SELECT * FROM `$table`").use { cursor ->
                while (cursor.moveToNext()) {
                    for (index in 0 until cursor.columnCount) {
                        assertFalse(
                            cursor.getString(index).orEmpty().contains(text),
                            "residue in $table column ${cursor.getColumnName(index)}"
                        )
                    }
                }
            }
        }
        listOf(context.filesDir, context.cacheDir).forEach { dir ->
            dir.walkTopDown().filter { it.isFile }.forEach { file ->
                assertFalse(file.readText().contains(text), "residue in ${file.name}")
            }
        }
    }
}
