package com.maodouchat.ai

import android.content.Context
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
import com.maodouchat.data.repository.AiTaskRepository
import com.maodouchat.domain.messaging.AiTaskReminderSchedulePolicy
import com.maodouchat.domain.messaging.parseGroupAiTasks
import com.maodouchat.network.TokenManager
import com.maodouchat.ui.screen.chatdetail.groupAiTaskEntities
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 群助手「保存到 AI 任务」的真实 Room 回归：
 * 模型抄回「买牛奶\t明天下午3点」后，标题与时间原文分家，dueAt 落库并立刻入提醒队列。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class GroupAiTasksPersistRoomTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var database: AppDatabase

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
    }

    @After
    fun tearDown() {
        database.close()
        unmockkAll()
    }

    @Test
    fun `saved group task keeps due text and resolves due time into the reminder queue`() = runTest {
        val now = System.currentTimeMillis()
        val parsed = parseGroupAiTasks("买牛奶\t明天下午3点", "tasks", nowMillis = now)
        val task = assertNotNull(parsed.single().dueText)
        assertEquals("买牛奶", parsed.single().title)
        assertEquals("明天下午3点", task)

        val entities = groupAiTaskEntities(
            targetChatId = "c-group",
            sourceQuery = "@AI 待办",
            tasks = parsed,
            now = now,
        )
        AiTaskRepository(database.aiTaskDao(), context).saveTasks(entities)

        val saved = assertNotNull(database.aiTaskDao().getById(entities.single().id))
        assertEquals("买牛奶", saved.title)
        assertEquals("明天下午3点", saved.dueText)
        assertNotNull(saved.dueAt)
        assertTrue(
            AiTaskReminderSchedulePolicy.shouldSchedule(
                isCompleted = saved.isCompleted,
                remindedAt = saved.remindedAt,
                dueAt = saved.dueAt,
                remindersAllowed = true,
            ),
            "落库后的群待办必须满足提醒排队资格",
        )
        val infos = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(AiTaskReminderWorkNaming.taskWorkName(saved.id))
            .get()
        assertEquals(1, infos.size, "有 dueAt 的群待办必须立刻入队")
        assertEquals(WorkInfo.State.ENQUEUED, infos.single().state)
    }
}
