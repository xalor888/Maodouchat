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
import com.maodouchat.core.model.AiTaskReminderWorkNaming
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.local.entity.ChatLockEntity
import com.maodouchat.data.repository.AiTaskRepository
import com.maodouchat.domain.messaging.AgentResolvedTime
import com.maodouchat.domain.messaging.InboxExtractItem
import com.maodouchat.domain.messaging.InboxExtractKind
import com.maodouchat.messaging.v2.MessagingV2Outbox
import com.maodouchat.network.TokenManager
import com.maodouchat.security.DefaultSecretConversationController
import io.mockk.every
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.unmockkConstructor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.runTest
import kotlin.test.assertNotNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 收件箱「建待办」：写库走 AiTaskRepository.saveTasks（真实 Room + 真 WorkManager），
 * 标题/时间原文/已解析 dueAt 与提取项一致；会话在点击前被锁时不得写库。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MaodouInboxBuildTaskTest {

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
            notificationCenter = com.maodouchat.data.repository.NotificationCenterRepository(
                context = context,
                tokenManagerProvider = { TokenManager.getInstance(context) },
                databaseProvider = { database },
                persistScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            ),
            userId = "u1",
            token = "token",
            getString = { "" },
        )
        MaodouInboxExtract.clearBuilt()
    }

    @After
    fun tearDown() {
        MaodouInboxExtract.clearBuilt()
        database.close()
        unmockkAll()
    }

    private fun item(
        key: String = "commitment|c1|明天下午3点前发我|明天下午3点",
        chatId: String = "c1",
        text: String = "明天下午3点前发我",
        dueRaw: String? = "明天下午3点",
        due: AgentResolvedTime? = AgentResolvedTime(
            dateTime = LocalDateTime.of(2026, 12, 9, 15, 0),
            hasTime = true,
            deadlineOnly = false,
        ),
    ) = InboxExtractItem(
        key = key,
        kind = InboxExtractKind.COMMITMENT,
        chatId = chatId,
        chatTitle = "产品群",
        sender = "Alice",
        text = text,
        dueRaw = dueRaw,
        due = due,
    )

    @Test
    fun `build task persists the same due text and resolved epoch as the item`() = runTest {
        database.chatDao().insertChats(listOf(ChatEntity(id = "c1", participantIds = "u1,u2")))
        val extract = item()
        val expectedDueAt = LocalDateTime.of(2026, 12, 9, 15, 0)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

        val built = MaodouInboxExtract.persistTask(context, ports, extract)

        assertTrue(built)
        assertTrue(extract.key in MaodouInboxExtract.built.value)
        val saved = assertNotNull(database.aiTaskDao().listRecent(10).single())
        assertEquals("c1", saved.chatId)
        assertEquals(extract.text, saved.title)
        assertEquals(extract.dueRaw, saved.dueText)
        assertEquals(expectedDueAt, saved.dueAt)
        val infos = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(AiTaskReminderWorkNaming.taskWorkName(saved.id))
            .get()
        assertEquals(1, infos.size)
        assertEquals(WorkInfo.State.ENQUEUED, infos.single().state)
    }

    @Test
    fun `locked chat is denied before any write`() = runTest {
        database.chatDao().insertChats(listOf(ChatEntity(id = "c-locked", participantIds = "u1,u2")))
        database.chatLockDao().upsert(
            ChatLockEntity(chatId = "c-locked", pinHash = "pbkdf2\$1\$salt\$hash", salt = "salt")
        )
        val extract = item(
            key = "commitment|c-locked|明天下午3点前发我|明天下午3点",
            chatId = "c-locked",
        )

        val built = MaodouInboxExtract.persistTask(context, ports, extract)

        assertFalse(built)
        assertFalse(extract.key in MaodouInboxExtract.built.value)
        assertTrue(database.aiTaskDao().listRecent(10).isEmpty())
        assertEquals(
            MaodouInboxExtract.BuildFailure.GATE_DENIED,
            MaodouInboxExtract.buildErrors.value[extract.key],
        )
    }

    /**
     * 建完待办 → 进程被杀 → 重开收件箱再点一次：`built` 只在内存里，
     * 重建后同一条提取项又显示「建待办」。id 必须由 item.key 派生，
     * 否则会落两行同内容任务、排两个提醒。
     */
    @Test
    fun `rebuilding the same item after process restart keeps a single row`() = runTest {
        database.chatDao().insertChats(listOf(ChatEntity(id = "c1", participantIds = "u1,u2")))
        val extract = item()

        assertTrue(MaodouInboxExtract.persistTask(context, ports, extract))
        val firstId = database.aiTaskDao().listRecent(10).single().id

        // 模拟进程重建：内存里的 built/building 清空，数据库照旧。
        MaodouInboxExtract.clearBuilt()
        assertTrue(MaodouInboxExtract.persistTask(context, ports, extract))

        val rows = database.aiTaskDao().listRecent(10)
        assertEquals(1, rows.size)
        assertEquals(firstId, rows.single().id)
        val infos = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(AiTaskReminderWorkNaming.taskWorkName(rows.single().id))
            .get()
        assertEquals(1, infos.size)
    }

    /** 落库异常也要变成可展示的失败，而不是按钮默默复位。 */
    @Test
    fun `write failure is surfaced and leaves no row`() = runTest {
        database.chatDao().insertChats(listOf(ChatEntity(id = "c1", participantIds = "u1,u2")))
        mockkConstructor(AiTaskRepository::class)
        coEvery { anyConstructed<AiTaskRepository>().saveTasks(any()) } throws
            IllegalStateException("disk full")
        val extract = item()

        val built = MaodouInboxExtract.persistTask(context, ports, extract)

        assertFalse(built)
        assertEquals(
            MaodouInboxExtract.BuildFailure.WRITE_FAILED,
            MaodouInboxExtract.buildErrors.value[extract.key],
        )
        assertFalse(extract.key in MaodouInboxExtract.built.value)
        assertTrue(database.aiTaskDao().listRecent(10).isEmpty())
    }

    /** 收起面板（或重试）时把失败提示清掉，下次打开是干净状态。 */
    @Test
    fun `closing the inbox clears build failures`() = runTest {
        database.chatDao().insertChats(listOf(ChatEntity(id = "c-locked", participantIds = "u1,u2")))
        database.chatLockDao().upsert(
            ChatLockEntity(chatId = "c-locked", pinHash = "pbkdf2\$1\$salt\$hash", salt = "salt")
        )
        val extract = item(
            key = "commitment|c-locked|明天下午3点前发我|明天下午3点",
            chatId = "c-locked",
        )
        MaodouInboxExtract.persistTask(context, ports, extract)
        assertTrue(MaodouInboxExtract.buildErrors.value.isNotEmpty())

        MaodouInboxExtract.close()

        assertTrue(MaodouInboxExtract.buildErrors.value.isEmpty())
    }

    /**
     * 第 19 轮欠账：persistTask 成功后已有 `buildErrors - item.key`，但没有断言。
     * 同一 key 先失败后成功，失败标记必须消失，否则 UI 会一直挂着「保存失败」。
     */
    @Test
    fun `successful retry removes the same key from build errors`() = runTest {
        database.chatDao().insertChats(listOf(ChatEntity(id = "c1", participantIds = "u1,u2")))
        val extract = item()
        mockkConstructor(AiTaskRepository::class)
        coEvery { anyConstructed<AiTaskRepository>().saveTasks(any()) } throws
            IllegalStateException("disk full")
        assertFalse(MaodouInboxExtract.persistTask(context, ports, extract))
        assertEquals(
            MaodouInboxExtract.BuildFailure.WRITE_FAILED,
            MaodouInboxExtract.buildErrors.value[extract.key],
        )

        unmockkConstructor(AiTaskRepository::class)
        assertTrue(MaodouInboxExtract.persistTask(context, ports, extract))

        assertFalse(
            "成功后必须把该 key 从 buildErrors 移除",
            extract.key in MaodouInboxExtract.buildErrors.value,
        )
    }
}
