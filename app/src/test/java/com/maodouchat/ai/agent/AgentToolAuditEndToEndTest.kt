package com.maodouchat.ai.agent

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ai.AiToolAudit
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.local.entity.MessageEntity
import com.maodouchat.data.repository.NotificationCenterRepository
import com.maodouchat.messaging.v2.MessagingV2Outbox
import com.maodouchat.network.TokenManager
import com.maodouchat.security.DefaultSecretConversationController
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 端到端：AI 经工具宿主读一个真实会话，审计表落一条元数据。
 *
 * 走的是生产同一路径——`AgentToolHost.execute(ports, …)` → 读工具 → `AgentToolAuditLog`；
 * 只替换了运行端口（内存 Room + 假账号），不 mock 读工具本身。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AgentToolAuditEndToEndTest {

    private lateinit var database: AppDatabase
    private lateinit var ports: AgentToolPorts

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val chatId = "c-e2e"
    private val secretBody = "项目代号蓝鲸，周五见"

    @Before
    fun setUp() {
        MaodouAgentService.currentSessionId.value = "s-e2e"
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        ports = AgentToolPorts(
            database = database,
            messagingV2Outbox = MessagingV2Outbox(
                database = database,
                dao = database.messagingV2Dao(),
                ownerUserId = { "u1" },
                deviceId = { 1 },
                wakeTransport = {},
                clock = { 0L },
            ),
            secretConversationController = DefaultSecretConversationController(
                context = context,
                database = database,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            ),
            notificationCenter = NotificationCenterRepository(
                context = context,
                tokenManagerProvider = { TokenManager.getInstance(context) },
                databaseProvider = { database },
                persistScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            ),
            userId = "u1",
            token = "token",
            getString = { "" },
        )
    }

    @After
    fun tearDown() {
        MaodouAgentService.currentSessionId.value = null
        database.close()
    }

    @Test
    fun `reading a chat records one audit row with chat tool and count only`() = runTest {
        database.chatDao().insertChats(
            listOf(ChatEntity(id = chatId, participantIds = "u1,u2", lastMessage = secretBody))
        )
        database.messageDao().insertMessages(
            listOf(
                MessageEntity(id = "m1", chatId = chatId, senderId = "u2", content = secretBody, timestamp = 1),
                MessageEntity(id = "m2", chatId = chatId, senderId = "u1", content = "收到", timestamp = 2),
            )
        )

        val result = AgentToolHost.execute(ports, "get_chat_history", mapOf("chatId" to chatId))

        assertTrue(result.contains(secretBody))
        val rows = AiToolAudit.recent(database, "u1")
        assertEquals(1, rows.size)
        assertEquals("get_chat_history", rows[0].toolName)
        assertEquals(chatId, rows[0].chatId)
        assertEquals("s-e2e", rows[0].sessionId)
        assertEquals(2, rows[0].resultCount)

        assertTrue(AiToolAudit.forChat(database, "u1", chatId).isNotEmpty())
        assertEquals(0, AiToolAudit.recent(database, "u2").size)
    }

    @Test
    fun `audit table stores metadata columns only and never message bodies`() = runTest {
        database.chatDao().insertChats(listOf(ChatEntity(id = chatId, participantIds = "u1,u2")))
        database.messageDao().insertMessage(
            MessageEntity(id = "m1", chatId = chatId, senderId = "u2", content = secretBody, timestamp = 1)
        )

        AgentToolHost.execute(ports, "get_chat_history", mapOf("chatId" to chatId))

        val columns = mutableListOf<String>()
        database.openHelper.readableDatabase
            .query("PRAGMA table_info(agent_tool_audit)")
            .use { cursor ->
                val nameIndex = cursor.getColumnIndexOrThrow("name")
                while (cursor.moveToNext()) columns += cursor.getString(nameIndex)
            }
        assertEquals(
            // reason 只记 rejected/expired 这类结算原因，与其余列同为元数据。
            setOf("id", "ownerUserId", "toolName", "chatId", "sessionId", "resultCount", "createdAt", "reason"),
            columns.toSet(),
        )

        database.openHelper.readableDatabase
            .query("SELECT * FROM agent_tool_audit")
            .use { cursor ->
                while (cursor.moveToNext()) {
                    for (index in 0 until cursor.columnCount) {
                        assertFalse(cursor.getString(index).orEmpty().contains(secretBody))
                        assertFalse(cursor.getString(index).orEmpty().contains("收到"))
                    }
                }
            }
    }
}
