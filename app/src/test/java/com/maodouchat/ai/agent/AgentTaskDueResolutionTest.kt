package com.maodouchat.ai.agent

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.repository.NotificationCenterRepository
import com.maodouchat.domain.messaging.AiTaskReminderSchedulePolicy
import com.maodouchat.messaging.v2.MessagingV2Outbox
import com.maodouchat.network.TokenManager
import com.maodouchat.security.DefaultSecretConversationController
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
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
 * AI 建任务必须落 dueAt，否则 WorkManager 永远不排队（shouldSchedule 要求 dueAt != null）。
 *
 * 走生产同一条路径：真实 Room + [AgentTaskWriteTools.createTask]，只替换运行端口。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AgentTaskDueResolutionTest {

    private lateinit var database: AppDatabase
    private lateinit var ports: AgentToolPorts
    private val scheduled = mutableListOf<com.maodouchat.data.local.entity.AiTaskEntity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val chatId = "c-due"

    @Before
    fun setUp() {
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
            onTaskCreated = { scheduled += it },
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `agent created task with relative due text gets a dueAt and becomes schedulable`() = runTest {
        database.chatDao().insertChats(listOf(ChatEntity(id = chatId, participantIds = "u1,u2")))
        val result = AgentTaskWriteTools.createTask(ports, chatId, "交周报", "明天下午3点")
        val taskId = result.substringAfter("Created task ").trim()
        val task = assertNotNull(database.aiTaskDao().getById(taskId))

        assertEquals("明天下午3点", task.dueText)
        assertNotNull(task.dueAt, "dueText 解析成功时必须写 dueAt，否则提醒永不入队")
        assertTrue(
            AiTaskReminderSchedulePolicy.shouldSchedule(
                isCompleted = task.isCompleted,
                remindedAt = task.remindedAt,
                dueAt = task.dueAt,
                remindersAllowed = true,
            ),
            "有 dueAt 的未完成任务必须通过 shouldSchedule",
        )
        assertEquals(listOf(task), scheduled, "任务落库后必须立刻交给提醒调度")
    }

    @Test
    fun `agent task without parseable due text keeps dueText and leaves dueAt null`() = runTest {
        database.chatDao().insertChats(listOf(ChatEntity(id = chatId, participantIds = "u1,u2")))
        val result = AgentTaskWriteTools.createTask(ports, chatId, "随手记", "看情况")
        val taskId = result.substringAfter("Created task ").trim()
        val task = assertNotNull(database.aiTaskDao().getById(taskId))

        assertEquals("看情况", task.dueText)
        assertEquals(null, task.dueAt)
        assertEquals(listOf(task), scheduled, "即使解析不出 dueAt，也要交给调度（由策略取消/跳过）")
    }
}
