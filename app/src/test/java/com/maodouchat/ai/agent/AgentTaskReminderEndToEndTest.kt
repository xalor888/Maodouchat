package com.maodouchat.ai.agent

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.maodouchat.ai.AiTaskReminderPreferences
import com.maodouchat.ai.AiTaskReminderScheduler
import com.maodouchat.core.model.AiTaskReminderWorkNaming
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.repository.NotificationCenterRepository
import com.maodouchat.messaging.v2.MessagingV2Outbox
import com.maodouchat.network.TokenManager
import com.maodouchat.security.DefaultSecretConversationController
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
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

// 真实缺陷的端到端回归：模型调 create_local_task 带「明天下午3点」，
// 必须同时落 dueAt 并把提醒排进 WorkManager——此前只有原文、队列里什么都没有。
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AgentTaskReminderEndToEndTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var database: AppDatabase
    private lateinit var ports: AgentToolPorts

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        mockkObject(TokenManager.Companion)
        every { TokenManager.getInstance(any()) } returns mockk(relaxed = true) {
            every { getUserId() } returns "u1"
            every { getToken() } returns "token"
        }
        AiTaskReminderPreferences.setTaskRemindersEnabled(context, true)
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
            onTaskCreated = { AiTaskReminderScheduler.scheduleTask(context, it) },
        )
    }

    @After
    fun tearDown() {
        database.close()
        unmockkAll()
    }

    @Test
    fun `agent created task with due text lands in the reminder queue`() = runTest {
        database.chatDao().insertChats(listOf(ChatEntity(id = "c-e2e", participantIds = "u1,u2")))

        val result = AgentTaskWriteTools.createTask(ports, "c-e2e", "交周报", "明天下午3点")
        val taskId = result.substringAfter("Created task ").trim()
        val task = assertNotNull(database.aiTaskDao().getById(taskId))

        assertNotNull(task.dueAt)
        val infos = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(AiTaskReminderWorkNaming.taskWorkName(taskId))
            .get()
        assertEquals(1, infos.size, "有 dueAt 的新任务必须立刻入队")
        assertEquals(WorkInfo.State.ENQUEUED, infos.single().state)
        assertTrue(infos.single().initialDelayMillis > 0)
    }
}
