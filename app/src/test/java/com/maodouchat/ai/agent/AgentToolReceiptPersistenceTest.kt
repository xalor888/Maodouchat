package com.maodouchat.ai.agent

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.toEntity
import com.maodouchat.data.local.entity.toModel
import com.maodouchat.domain.messaging.AgentToolReceiptPolicy
import com.maodouchat.domain.messaging.ToolReceipt
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 回执台账落库：断言写进去的行能被「另一个进程」读出来——这正是杀进程恢复的前提。
 * 同时锁住指纹口径：参数键顺序不同的同一动作必须命中同一行。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AgentToolReceiptPersistenceTest {

    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
        )
            // 生产侧这些 DAO 方法由 LocalAiRoomAccess.onDb 包到 IO 线程；测试直接同步调用。
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun store() = database.agentToolReceiptDao()

    private fun receipt(
        callId: String = "c1",
        args: String = """{"chatId":"chat-1","text":"hi"}""",
        state: ToolReceipt.State = ToolReceipt.State.COMPLETED,
        turnKey: String = "s1#1"
    ) = ToolReceipt(
        callId = callId,
        toolName = "send_text_message",
        argumentsJson = args,
        result = "Queued m_1",
        state = state,
        turnKey = turnKey,
        executedAt = 1L
    )

    @Test
    fun `a recorded receipt is readable after a process restart`() {
        store().upsertBlocking(receipt().toEntity("u1"))
        val fingerprint = AgentToolReceiptPolicy.fingerprint(
            "send_text_message",
            """{"chatId":"chat-1","text":"hi"}"""
        )
        val restored = store().findBlocking("u1", "s1#1", fingerprint)?.toModel()
        assertEquals(ToolReceipt.State.COMPLETED, restored?.state)
        assertEquals("Queued m_1", restored?.result)
    }

    @Test
    fun `argument key order does not create a second receipt row`() {
        assertEquals(
            AgentToolReceiptPolicy.fingerprint("send_text_message", """{"chatId":"chat-1","text":"hi"}"""),
            AgentToolReceiptPolicy.fingerprint("send_text_message", """{"text":"hi","chatId":"chat-1"}""")
        )
        store().upsertBlocking(
            receipt(args = """{"chatId":"chat-1","text":"hi"}""").toEntity("u1")
        )
        // 同一动作（只是键序不同）再写一次：主键相同，只能是同一行被覆盖。
        store().upsertBlocking(
            receipt(callId = "c2", args = """{"text":"hi","chatId":"chat-1"}""")
                .toEntity("u1")
                .copy(result = "Queued m_2")
        )
        val fingerprint = AgentToolReceiptPolicy.fingerprint(
            "send_text_message",
            """{"text":"hi","chatId":"chat-1"}"""
        )
        val row = store().findBlocking("u1", "s1#1", fingerprint)
        assertEquals("c2", row?.callId)
        assertEquals("Queued m_2", row?.result)
    }

    @Test
    fun `awaiting approval rows are found for their own turn only`() {
        store().upsertBlocking(
            receipt(callId = "c1", state = ToolReceipt.State.AWAITING_APPROVAL).toEntity("u1")
        )
        store().upsertBlocking(
            receipt(callId = "c2", state = ToolReceipt.State.AWAITING_APPROVAL, turnKey = "s1#2").toEntity("u1")
        )
        val pending = store().pendingApprovalsBlocking("u1", "s1#1")
        assertEquals(1, pending.size)
        assertEquals("c1", pending.single().callId)
    }

    @Test
    fun `another user cannot see this user's receipts`() {
        store().upsertBlocking(receipt().toEntity("u1"))
        val fingerprint = AgentToolReceiptPolicy.fingerprint(
            "send_text_message",
            """{"chatId":"chat-1","text":"hi"}"""
        )
        assertNull(store().findBlocking("u2", "s1#1", fingerprint))
    }

    @Test
    fun `unknown state text degrades to started so the tool is never re-run blindly`() {
        store().upsertBlocking(receipt().toEntity("u1").copy(state = "SOMETHING_NEW"))
        val fingerprint = AgentToolReceiptPolicy.fingerprint(
            "send_text_message",
            """{"chatId":"chat-1","text":"hi"}"""
        )
        assertEquals(
            ToolReceipt.State.STARTED,
            store().findBlocking("u1", "s1#1", fingerprint)?.toModel()?.state
        )
    }
}
