package com.maodouchat.ai

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.maodouchat.core.model.AiTaskReminderWorkNaming
import com.maodouchat.data.local.entity.AiTaskEntity
import com.maodouchat.network.TokenManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 提醒链路：任务到点前入队、到点/已完成/已提醒的排队规则，以及 initialDelay 的计算。
 * 这里只覆盖「是否入队 + 延迟」——Worker 的展示/重试在 AiTaskReminderExecution，另有门禁。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AiTaskReminderSchedulingTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var workManager: WorkManager

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder()
                .setExecutor(SynchronousExecutor())
                .setMinimumLoggingLevel(android.util.Log.DEBUG)
                .build(),
        )
        workManager = WorkManager.getInstance(context)
        mockkObject(TokenManager.Companion)
        every { TokenManager.getInstance(any()) } returns mockk(relaxed = true) {
            every { getUserId() } returns "u1"
            every { getToken() } returns "token"
        }
        // 提醒开关默认开启，这里显式写一遍，避免受本机偏好影响。
        AiTaskReminderPreferences.setTaskRemindersEnabled(context, true)
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    private fun task(
        id: String,
        dueAt: Long?,
        isCompleted: Boolean = false,
        remindedAt: Long? = null,
    ) = AiTaskEntity(
        id = id,
        chatId = "c1",
        sourceQuery = "q",
        title = "交周报",
        dueText = "明天下午3点",
        dueAt = dueAt,
        isCompleted = isCompleted,
        remindedAt = remindedAt,
    )

    private fun workInfos(taskId: String): List<WorkInfo> =
        workManager.getWorkInfosForUniqueWork(AiTaskReminderWorkNaming.taskWorkName(taskId)).get()

    @Test
    fun `future dueAt enqueues work with the matching initial delay`() {
        val now = System.currentTimeMillis()
        val dueAt = now + 90 * 60_000L

        AiTaskReminderScheduler.scheduleTask(context, task("t-future", dueAt))

        val infos = workInfos("t-future")
        assertEquals(1, infos.size)
        assertEquals(WorkInfo.State.ENQUEUED, infos.single().state)
        // enqueue 与断言之间会过去几毫秒，允许 5 秒误差。
        val delay = infos.single().initialDelayMillis
        assertTrue(
            delay in (dueAt - now - 5_000)..(dueAt - now + 5_000),
            "initialDelay 应接近 dueAt - now，实际 $delay",
        )
    }

    @Test
    fun `past dueAt still enqueues immediately using the minimum delay`() {
        val past = System.currentTimeMillis() - 60 * 60_000L

        AiTaskReminderScheduler.scheduleTask(context, task("t-past", past))

        val info = workInfos("t-past").single()
        assertEquals(WorkInfo.State.ENQUEUED, info.state)
        assertTrue(info.initialDelayMillis <= 5_000, "已过期任务应尽快触发，实际 ${info.initialDelayMillis}")
    }

    @Test
    fun `completed or already reminded tasks are not enqueued`() {
        val future = System.currentTimeMillis() + 60 * 60_000L

        AiTaskReminderScheduler.scheduleTask(context, task("t-done", future, isCompleted = true))
        AiTaskReminderScheduler.scheduleTask(context, task("t-reminded", future, remindedAt = 1L))

        assertTrue(workInfos("t-done").isEmpty(), "已完成任务不得入队")
        assertTrue(workInfos("t-reminded").isEmpty(), "已提醒任务不得入队")
    }

    @Test
    fun `rescheduling a completed task cancels the pending work`() {
        val future = System.currentTimeMillis() + 60 * 60_000L
        AiTaskReminderScheduler.scheduleTask(context, task("t-cancel", future))
        assertEquals(WorkInfo.State.ENQUEUED, workInfos("t-cancel").single().state)

        AiTaskReminderScheduler.scheduleTask(context, task("t-cancel", future, isCompleted = true))

        val infos = workInfos("t-cancel")
        assertFalse(infos.any { it.state == WorkInfo.State.ENQUEUED }, "完成后重排必须取消排队")
    }
}
