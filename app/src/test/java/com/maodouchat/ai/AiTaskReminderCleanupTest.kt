package com.maodouchat.ai

import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.maodouchat.core.model.AiTaskReminderWorkNaming
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.AiTaskEntity
import com.maodouchat.data.repository.AiTaskRepository
import com.maodouchat.domain.messaging.NotificationSlotPolicy
import com.maodouchat.network.TokenManager
import com.maodouchat.notification.NotificationInfrastructure
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 第 20 轮回归：打开「AI 待办」页只能清托盘，不能取消还没到期的提醒作业。
 *
 * 三档行为各一条（未来 / 已发过 / 已完成），另有显式取消路径
 * （setCompleted / delete / cancelAll）的对照，确认修法没有顺手改坏别处语义。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AiTaskReminderCleanupTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var database: AppDatabase
    private lateinit var workManager: WorkManager

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        workManager = WorkManager.getInstance(context)
        mockkObject(TokenManager.Companion)
        every { TokenManager.getInstance(any()) } returns mockk(relaxed = true) {
            every { getUserId() } returns "u1"
            every { getToken() } returns "token"
        }
        AiTaskReminderPreferences.setTaskRemindersEnabled(context, true)
        NotificationInfrastructure.ensureChannels(context)
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        // 测试里不同时起真库单例与真 WorkManager：DAO 走内存库，异步改同步执行。
        AiTaskReminderCleanup.daoProvider = { database.aiTaskDao() }
        AiTaskReminderCleanup.launcher = { block -> runBlocking { block() } }
    }

    @After
    fun tearDown() {
        AiTaskReminderCleanup.port = AiTaskReminderCleanup.productionPort
        AiTaskReminderCleanup.daoProvider = {
            runCatching { com.maodouchat.MaodouchatApp.instance.database.aiTaskDao() }.getOrNull()
        }
        AiTaskReminderCleanup.launcher = { block -> runBlocking { block() } }
        clearTray()
        database.close()
        unmockkAll()
    }

    private fun task(
        id: String,
        dueAt: Long?,
        chatId: String = "c1",
        isCompleted: Boolean = false,
        remindedAt: Long? = null,
    ) = AiTaskEntity(
        id = id,
        chatId = chatId,
        sourceQuery = "inbox:commitment",
        title = "交周报",
        dueText = "明天下午3点",
        dueAt = dueAt,
        isCompleted = isCompleted,
        remindedAt = remindedAt,
    )

    private fun workInfos(taskId: String): List<WorkInfo> =
        workManager.getWorkInfosForUniqueWork(AiTaskReminderWorkNaming.taskWorkName(taskId)).get()

    private fun postTray(taskId: String, chatId: String = "c1") {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notification = NotificationCompat.Builder(context, NotificationInfrastructure.CHANNEL_AI_TASKS)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setGroup(NotificationSlotPolicy.aiTaskGroupKey(chatId))
            .build()
        manager.notify(
            NotificationSlotPolicy.AI_TASK_TAG,
            NotificationSlotPolicy.aiTaskNotifyId(taskId),
            notification,
        )
    }

    private fun trayTitles(chatId: String = "c1"): List<String> {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val groupKey = NotificationSlotPolicy.aiTaskGroupKey(chatId)
        return manager.activeNotifications
            .filter {
                it.tag == NotificationSlotPolicy.AI_TASK_TAG &&
                    it.notification.group == groupKey
            }
            .map { it.notification.channelId }
    }

    private fun clearTray() {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.activeNotifications.forEach { manager.cancel(it.tag, it.id) }
    }

    @Test
    fun `future reminder survives opening the tasks page`() {
        val future = System.currentTimeMillis() + 2 * 60 * 60_000L
        val entity = task("t-future", future)
        runBlocking { database.aiTaskDao().upsertAll(listOf(entity)) }
        AiTaskReminderScheduler.scheduleTask(context, entity)
        assertEquals(WorkInfo.State.ENQUEUED, workInfos("t-future").single().state)

        // 「打开待办页」的清理逻辑：此前这里会把该会话所有任务的作业一并取消。
        AiTaskReminderCleanup.cancelForChatAsync(context, "c1")

        assertEquals(
            WorkInfo.State.ENQUEUED,
            workInfos("t-future").single().state,
            "未到期的提醒必须留在队列里，看一眼待办页不能撤掉未来提醒",
        )
    }

    @Test
    fun `already reminded task is cleaned up on opening the tasks page`() {
        val past = System.currentTimeMillis() - 60 * 60_000L
        val entity = task("t-reminded", past)
        runBlocking { database.aiTaskDao().upsertAll(listOf(entity)) }
        AiTaskReminderScheduler.scheduleTask(context, entity)
        // 模拟 Worker 已经发过提醒：remindedAt 落库，作业可能还在排队（失败重排等）。
        runBlocking {
            database.aiTaskDao().upsertAll(listOf(entity.copy(remindedAt = System.currentTimeMillis() - 1_000)))
        }
        assertEquals(WorkInfo.State.ENQUEUED, workInfos("t-reminded").single().state)
        postTray("t-reminded")

        AiTaskReminderCleanup.cancelForChatAsync(context, "c1")

        assertFalse(
            workInfos("t-reminded").any { it.state == WorkInfo.State.ENQUEUED },
            "已经发过的提醒不该再留着排队作业",
        )
        assertTrue(trayTitles().isEmpty(), "托盘应被清空")
    }

    @Test
    fun `completed task is cleaned up on opening the tasks page`() {
        val future = System.currentTimeMillis() + 60 * 60_000L
        val entity = task("t-done", future)
        runBlocking { database.aiTaskDao().upsertAll(listOf(entity)) }
        AiTaskReminderScheduler.scheduleTask(context, entity)
        assertEquals(WorkInfo.State.ENQUEUED, workInfos("t-done").single().state)
        runBlocking {
            database.aiTaskDao().setCompleted("t-done", true, System.currentTimeMillis(), System.currentTimeMillis())
        }
        postTray("t-done")

        AiTaskReminderCleanup.cancelForChatAsync(context, "c1")

        assertFalse(
            workInfos("t-done").any { it.state == WorkInfo.State.ENQUEUED },
            "已完成任务不该还留着提醒作业",
        )
        assertTrue(trayTitles().isEmpty(), "托盘应被清空")
    }

    @Test
    fun `port sequence is ids then cancel each then tray`() {
        val port = RecordingPort(listOf("t2", "t1"))
        AiTaskReminderCleanup.port = port

        AiTaskReminderCleanup.cancelForChatAsync(context, "c1")

        assertEquals(
            listOf("ids:c1", "cancel:t2", "cancel:t1", "tray:c1"),
            port.calls,
            "清理顺序必须是先取 id、再逐个取消、最后清托盘",
        )
    }

    @Test
    fun `missing repository degrades to tray cleanup without cancelling work`() {
        val port = RecordingPort(null)
        AiTaskReminderCleanup.port = port

        AiTaskReminderCleanup.cancelForChatAsync(context, "c1")

        assertEquals(
            listOf("ids:c1", "tray:c1"),
            port.calls,
            "仓库不可用时只能降级为清托盘，不能凭空取消作业",
        )
    }

    @Test
    fun `unavailable app instance does not throw and still clears the tray`() {
        AiTaskReminderCleanup.daoProvider = { null }
        postTray("t-orphan")

        AiTaskReminderCleanup.cancelForChatAsync(context, "c1")

        assertTrue(trayTitles().isEmpty(), "拿不到 App/仓库时托盘仍应清掉")
    }

    @Test
    fun `explicit setCompleted still cancels the queued reminder`() {
        val future = System.currentTimeMillis() + 60 * 60_000L
        val entity = task("t-complete", future)
        runBlocking { database.aiTaskDao().upsertAll(listOf(entity)) }
        AiTaskReminderScheduler.scheduleTask(context, entity)
        assertEquals(WorkInfo.State.ENQUEUED, workInfos("t-complete").single().state)

        runBlocking {
            AiTaskRepository(database.aiTaskDao(), context).setCompleted("t-complete", true)
        }

        assertFalse(workInfos("t-complete").any { it.state == WorkInfo.State.ENQUEUED })
    }

    @Test
    fun `explicit delete still cancels the queued reminder`() {
        val future = System.currentTimeMillis() + 60 * 60_000L
        val entity = task("t-delete", future)
        runBlocking { database.aiTaskDao().upsertAll(listOf(entity)) }
        AiTaskReminderScheduler.scheduleTask(context, entity)
        assertEquals(WorkInfo.State.ENQUEUED, workInfos("t-delete").single().state)

        runBlocking { AiTaskRepository(database.aiTaskDao(), context).delete("t-delete") }

        assertFalse(workInfos("t-delete").any { it.state == WorkInfo.State.ENQUEUED })
        assertTrue(runBlocking { database.aiTaskDao().listRecent(10) }.isEmpty())
    }

    @Test
    fun `explicit cancelAll still cancels every queued reminder`() {
        val future = System.currentTimeMillis() + 60 * 60_000L
        val first = task("t-all-1", future)
        val second = task("t-all-2", future)
        runBlocking { database.aiTaskDao().upsertAll(listOf(first, second)) }
        AiTaskReminderScheduler.scheduleTask(context, first)
        AiTaskReminderScheduler.scheduleTask(context, second)
        assertEquals(WorkInfo.State.ENQUEUED, workInfos("t-all-1").single().state)
        assertEquals(WorkInfo.State.ENQUEUED, workInfos("t-all-2").single().state)

        AiTaskReminderScheduler.cancelAll(context)

        assertFalse(workInfos("t-all-1").any { it.state == WorkInfo.State.ENQUEUED })
        assertFalse(workInfos("t-all-2").any { it.state == WorkInfo.State.ENQUEUED })
    }

    private class RecordingPort(private val ids: List<String>?) : AiTaskReminderCleanup.Port {
        val calls = mutableListOf<String>()

        override suspend fun settledTaskIds(chatId: String): List<String>? {
            calls += "ids:$chatId"
            return ids
        }

        override fun cancelTask(context: Context, taskId: String) {
            calls += "cancel:$taskId"
        }

        override fun clearChatTray(context: Context, chatId: String) {
            calls += "tray:$chatId"
        }
    }
}
