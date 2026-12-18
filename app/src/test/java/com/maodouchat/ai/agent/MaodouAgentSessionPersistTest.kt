package com.maodouchat.ai.agent

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.BallState
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.AgentSessionEntity
import com.maodouchat.data.local.entity.encodeAgentMessages
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentSession
import com.maodouchat.domain.messaging.AgentSessionCodec
import com.maodouchat.domain.messaging.LocalAiCompletion
import com.maodouchat.domain.messaging.LocalAiProvider
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 会话落盘的主线程成本与写量：12 个会话 × 每个 200 条消息，从主线程触发一次落盘。
 *
 * 三条守卫：
 * - 阻塞探针：落盘期间主线程 ticker 不能失步（旧实现 runBlocking 写整库，必红）；
 * - 写量：一次回复只 upsert 1 行，且不再 delete 全部会话（DAO 探针计数）；
 * - 快照：落盘内容必须是 persist 时刻的值，之后的改动不得混进去。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MaodouAgentSessionPersistTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val owner = "u-persist"
    private val mainExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val mainDispatcher = mainExecutor.asCoroutineDispatcher()

    private lateinit var database: AppDatabase
    private lateinit var persistScope: CoroutineScope

    private val provider = LocalAiProvider(
        id = "p-persist",
        name = "fake",
        baseUrl = "https://example.invalid/v1",
        apiKey = "k",
        model = "m",
    )

    /** 生产写路径自报的写量（比解析 SQL 文本更直接）。 */
    private var oneRowUpserts = 0
    private var replacedAll = 0

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        oneRowUpserts = 0
        replacedAll = 0
        LocalAiSessionStorage.writeProbe = { oneRow, all ->
            if (oneRow) oneRowUpserts++
            if (all) replacedAll++
        }
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryCallback(
                { sql, _ ->
                    // 回调在独立执行器上，统计本身也要线程安全。
                    StatementRecorder.record(sql)
                },
                Executors.newSingleThreadExecutor(),
            )
            .build()
        LocalAiSessionStorage.databaseProvider = { database }
        LocalAiSessionStorage.ownerProvider = { owner }
        LocalAiSessionStorage.migrate = { _, _ -> }
        persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        MaodouAgentService.persistScope = { persistScope }
        MaodouAgentService.resetPersistenceForTest()

        MaodouAgentService.sessions.clear()
        MaodouAgentService.messages.clear()
        MaodouAgentService.currentSessionId.value = null
        MaodouAgentService.pendingApproval.value = null
        MaodouAgentService.expiredApprovalNotice.value = false
        MaodouAgentService.ballState.value = BallState.IDLE
        MaodouAgentService.errorMessage.value = null
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        MaodouAgentService.resetPersistenceForTest()
        MaodouAgentService.persistScope = MaodouAgentService.defaultPersistScope
        MaodouAgentService.turnScope = MaodouAgentService.defaultTurnScope
        LocalAiSessionStorage.writeProbe = null
        LocalAiSessionStorage.writeHook = null
        LocalAiSessionStorage.databaseProvider = LocalAiSessionStorage.defaultDatabaseProvider
        LocalAiSessionStorage.ownerProvider = LocalAiSessionStorage.defaultOwnerProvider
        LocalAiSessionStorage.migrate = { context, ownerUserId ->
            LocalAiRoomAccess.migrateIfNeeded(context, ownerUserId)
        }
        MaodouAgentService.sessions.clear()
        MaodouAgentService.messages.clear()
        MaodouAgentService.currentSessionId.value = null
        MaodouAgentService.pendingApproval.value = null
        MaodouAgentService.expiredApprovalNotice.value = false
        MaodouAgentService.ballState.value = BallState.IDLE
        MaodouAgentService.errorMessage.value = null
        persistScope.cancel()
        mainDispatcher.close()
        mainExecutor.shutdownNow()
        database.close()
        StatementRecorder.reset()
    }

    /**
     * 12 个会话 × 每个 200 条消息（`MAX_STORED_SESSIONS` 是 12）；
     * 最后一个就是「当前会话」，回复落盘不会把库存顶出上限。
     */
    private fun seedFullStore() {
        val sessions = (0 until AgentSessionCodec.MAX_STORED_SESSIONS).map { s ->
            val id = if (s == AgentSessionCodec.MAX_STORED_SESSIONS - 1) CURRENT_ID else "s-seed-$s"
            AgentSession(
                id = id,
                title = "会话 $s",
                createdAt = s.toLong(),
                messages = (0 until 200).map { m ->
                    AgentChatMessage(role = if (m % 2 == 0) "user" else "assistant", content = "第 $s 个会话第 $m 条消息正文")
                },
            )
        }
        runBlocking {
            sessions.forEach { session ->
                database.agentSessionDao().upsertOneBlocking(
                    owner,
                    session.toEntity(owner, sortOrder = 0),
                )
            }
        }
        MaodouAgentService.sessions.addAll(sessions)
    }

    private fun installCurrentSession(): AgentSession {
        // 把种子里的「当前会话」重置为空，后面的用例只围绕本轮新增的消息断言。
        val index = MaodouAgentService.sessions.indexOfFirst { it.id == CURRENT_ID }
        val session = MaodouAgentService.sessions[index].copy(messages = emptyList())
        MaodouAgentService.sessions[index] = session
        MaodouAgentService.switchSession(context, session.id)
        assertEquals(emptyList<AgentChatMessage>(), MaodouAgentService.messages.toList())
        return session
    }

    /** 把 12 个会话的消息正文加到 ~4KB 一条，模拟真实长对话（编码后 ~500KB/会话）。 */
    private fun seedLargeBody() {
        val body = "这是一段用于模拟真实聊天记录的长文本，".repeat(120)
        (0 until AgentSessionCodec.MAX_STORED_SESSIONS).forEach { index ->
            val session = MaodouAgentService.sessions[index]
            MaodouAgentService.sessions[index] = session.copy(
                messages = session.messages.map { it.copy(content = body) },
            )
        }
    }

    private var markTickDuring: Int = 0

    private companion object {
        const val CURRENT_ID = "s-current"
    }

    /**
     * 主线程心跳探针：主线程调度器只有一个线程；一次慢写（200ms）期间，
     * ticker 若还能继续跑，说明写库根本没占用主线程。
     *
     * 反证见 `regression control` 用例：临时把 fase 改回同步全量写后它必红。
     */
    @Test
    fun `one slow persist leaves the single main dispatcher free to tick`() = runBlocking {
        seedFullStore()
        installCurrentSession()
        repeat(200) { MaodouAgentService.messages.add(AgentChatMessage(role = "user", content = "新增消息 $it")) }
        val writeStarted = java.util.concurrent.CountDownLatch(1)
        val releaseWrite = java.util.concurrent.CountDownLatch(1)
        LocalAiSessionStorage.writeHook = {
            writeStarted.countDown()
            releaseWrite.await(5, TimeUnit.SECONDS)
        }

        // 生产调用点在 Main 上；这里同样从 Main 发起，但用独立协程观察它是否阻塞调度器。
        val persistJob = launch(mainDispatcher) { MaodouAgentService.persistSuspend(context) }
        try {
            assertTrue("慢写必须已经开始", writeStarted.await(5, TimeUnit.SECONDS))

            // 写还挂在 IO 上时，Main 必须能跑一个任务。若 persistSuspend 同步占用 Main，
            // 这个 withContext 会一直排到写结束，超时即证明阻塞。
            val mainSchedulable = runCatching {
                withTimeout(1_000) { withContext(mainDispatcher) { } }
            }.isSuccess
            assertTrue(
                "写盘期间 Main 无法调度——persistSuspend 同步占用了主线程",
                mainSchedulable,
            )
        } finally {
            releaseWrite.countDown()
            persistJob.join()
            LocalAiSessionStorage.writeHook = null
        }
    }

    @Test
    fun `regression control - blocking persist stops the main dispatcher`() = runBlocking {
        seedFullStore()
        installCurrentSession()
        // 模拟慢磁盘：2400 条消息调试/低端机上真会到百毫秒级。
        seedLargeBody()

        val mainScope = CoroutineScope(SupervisorJob() + mainDispatcher)
        val ticks = TickProbe(mainScope)
        delay(50)
        val before = ticks.count()

        // 旧实现形态：在主调度器线程里同步写整库。为让本用例独立于生产代码，
        // 这里直接用手上的 DAO 跑一遍 replaceAll（与改前 persist 同一写量）。
        val tickBeforeCounter = ticks.count()
        withContext(mainDispatcher) {
            database.agentSessionDao().replaceAllBlocking(
                owner,
                MaodouAgentService.sessions.toList().mapIndexed { i, session ->
                    AgentSessionEntity(
                        ownerUserId = owner,
                        id = session.id,
                        title = session.title,
                        createdAt = session.createdAt,
                        messagesJson = encodeAgentMessages(session.messages),
                        sortOrder = i,
                    )
                },
            )
            markTickDuring = ticks.count() - tickBeforeCounter
        }
        val duringWrite = markTickDuring

        delay(400)
        ticks.stop()
        LocalAiSessionStorage.writeHook = null

        assertTrue(
            "同步写 200ms 期间心跳跑了 $duringWrite 次，异步写时是两位数；旧实现应当把主线程卡到个位数",
            duringWrite <= 3,
        )
    }

    @Test
    fun `one reply upserts exactly one session row and never deletes the others`() = runBlocking {
        seedFullStore()
        installCurrentSession()
        MaodouAgentService.messages.add(AgentChatMessage(role = "assistant", content = "回复正文"))
        oneRowUpserts = 0
        replacedAll = 0

        MaodouAgentService.persistSuspend(context)

        assertEquals("一次回复应当只做 1 次单行 upsert", 1, oneRowUpserts)
        assertEquals("一次回复不得整表 replaceAll", 0, replacedAll)
        val sql = StatementRecorder.statements()
        // 只统计「整账号删光」——保留上限裁剪是合法的单行删除，不算全量重写。
        val deletes = sql.filter {
            it.contains("DELETE FROM agent_sessions", ignoreCase = true) && !it.contains("AND id", ignoreCase = true)
        }
        assertTrue("一次回复不得删任何会话行，实际：$deletes", deletes.isEmpty())
        assertEquals(AgentSessionCodec.MAX_STORED_SESSIONS, database.agentSessionDao().sessionsForOwnerBlocking(owner).size)
    }

    /**
     * 真实入口：`send` → 引擎 → `AssistantFinal` → 落盘。
     * 断言写量仍是「1 行增量 + 0 次整表」，而不是手工调用 persist 时才成立。
     */
    @Test
    fun `assistant final through the engine persists one row incrementally`() = runBlocking {
        seedFullStore()
        installCurrentSession()
        mockkObject(LocalAiProviderStore)
        every { LocalAiProviderStore.activeProvider(any()) } returns provider
        com.maodouchat.session.CurrentSession.override = {
            com.maodouchat.domain.messaging.SessionSnapshot(token = "t", userId = owner)
        }
        io.mockk.mockkObject(com.maodouchat.network.TokenManager.Companion)
        every { com.maodouchat.network.TokenManager.getInstance(any()) } returns io.mockk.mockk(relaxed = true) {
            every { getUserId() } returns owner
        }
        com.maodouchat.ai.AiPrivacyPreferences.enableAllDefaults(context)
        try {
            MaodouAgentService.turnScope = { CoroutineScope(SupervisorJob() + Dispatchers.Unconfined) }
            MaodouAgentService.modelComplete = { _, _, _, _ -> LocalAiCompletion.Text("端到端回复") }
            oneRowUpserts = 0
            replacedAll = 0
            MaodouAgentService.send(context, "端到端提问")
            assertTrue(
                "send 应当先通过隐私门闩，实际 errorMessage=${MaodouAgentService.errorMessage.value}",
                MaodouAgentService.errorMessage.value == null,
            )
            // 真流式后 AssistantFinal 在 turn 协程里才落盘；先等本轮结束再等队列，
            // 否则可能只看到 send 那笔用户消息写入就断言（会随调度撞成假红）。
            MaodouAgentService.awaitTurnForTest()
            MaodouAgentService.awaitPendingPersists()

            // send 先落一次用户消息，AssistantFinal 再落一次回复：两次都是单行增量。
            assertEquals("send + AssistantFinal 共 2 次单行 upsert", 2, oneRowUpserts)
            assertEquals("AssistantFinal 不得整表 replaceAll", 0, replacedAll)
            assertEquals("端到端回复", MaodouAgentService.messages.last().content)
            val stored = database.agentSessionDao().sessionsForOwnerBlocking(owner).single { it.id == CURRENT_ID }
            val parsed = AgentSessionCodec.parseSessions("[${jsonOf(stored)}]").single()
            assertEquals("端到端回复", parsed.messages.last().content)
        } finally {
            com.maodouchat.ai.AiPrivacyPreferences.revoke(context)
            io.mockk.unmockkObject(com.maodouchat.network.TokenManager.Companion)
            com.maodouchat.session.CurrentSession.override = null
            MaodouAgentService.turnScope = MaodouAgentService.defaultTurnScope
            MaodouAgentService.modelComplete = MaodouAgentService.defaultModelComplete
            unmockkObject(LocalAiProviderStore)
        }
    }

    @Test
    fun `legacy store with more rows than the cap converges to twelve on one reply`() = runBlocking {
        seedFullStore()
        // 模拟历史遗留：库里已有 13 行（旧版本上限变更/导入残留）。
        database.agentSessionDao().upsertOneBlocking(
            owner,
            AgentSessionEntity(owner, "s-legacy", "遗留", 0L, "[]", 0),
        )
        installCurrentSession()
        MaodouAgentService.persistSuspend(context)
        assertEquals(
            AgentSessionCodec.MAX_STORED_SESSIONS,
            database.agentSessionDao().sessionsForOwnerBlocking(owner).size,
        )
    }

    @Test
    fun `persisted payload is the snapshot at persist time not a later reread`() = runBlocking {
        seedFullStore()
        installCurrentSession()
        MaodouAgentService.messages.add(AgentChatMessage(role = "user", content = "快照时刻的消息"))
        MaodouAgentService.messages.add(AgentChatMessage(role = "assistant", content = "快照时刻的回复"))

        val write = MaodouAgentService.persistForTest(context)
        // 落盘已交给 IO 之后立刻改内存：库里的内容不能跟着变。
        MaodouAgentService.messages.add(AgentChatMessage(role = "user", content = "落盘后才出现的消息"))
        write.await()

        val row = database.agentSessionDao().sessionsForOwnerBlocking(owner).single { it.id == "s-current" }
        val stored = AgentSessionCodec.parseSessions("[${jsonOf(row)}]").single()
        assertEquals(
            listOf("快照时刻的消息", "快照时刻的回复"),
            stored.messages.map { it.content },
        )
    }

    @Test
    fun `in-flight persist cannot write the old session onto the newly switched id`() = runBlocking {
        seedFullStore()
        val first = installCurrentSession()
        MaodouAgentService.messages.add(AgentChatMessage(role = "user", content = "旧会话的内容"))
        val write = MaodouAgentService.persistForTest(context)

        MaodouAgentService.newSession(context)
        MaodouAgentService.messages.add(AgentChatMessage(role = "user", content = "新会话的内容"))
        MaodouAgentService.persistSuspend(context)
        write.await()

        val rows = database.agentSessionDao().sessionsForOwnerBlocking(owner)
        assertEquals(
            listOf("旧会话的内容"),
            AgentSessionCodec.parseSessions("[${jsonOf(rows.single { it.id == first.id })}]").single().messages.map { it.content },
        )
        val newId = MaodouAgentService.currentSessionId.value!!
        assertTrue("新会话必须有自己的行", rows.any { it.id == newId })
    }

    private fun jsonOf(row: AgentSessionEntity): String =
        """{"id":"${row.id}","title":"${row.title}","createdAt":${row.createdAt},"messages":${row.messagesJson}}"""

    private fun AgentSession.toEntity(o: String, sortOrder: Int): AgentSessionEntity =
        AgentSessionEntity(
            ownerUserId = o,
            id = id,
            title = title,
            createdAt = createdAt,
            messagesJson = encodeAgentMessages(messages),
            sortOrder = sortOrder,
        )

    /**
     * 主线程心跳探针：每 5ms 往给定调度器排一次 tick。
     * 主线程被同步写占住时，心跳次数骤降（理想为 0）。
     */
    private class TickProbe(private val scope: CoroutineScope) {
        private val ticksDone = java.util.concurrent.atomic.AtomicInteger(0)
        @Volatile private var running = true
        private val job = scope.launch {
            while (running) {
                delay(5)
                ticksDone.incrementAndGet()
            }
        }

        fun count(): Int = ticksDone.get()

        fun stop() {
            running = false
            job.cancel()
        }
    }

    private object StatementRecorder {
        private val lock = Any()
        private var entries = mutableListOf<String>()

        fun record(sql: String) {
            synchronized(lock) { entries += sql }
        }

        fun statements(): List<String> = synchronized(lock) { entries.toList() }

        fun reset() = synchronized(lock) { entries = mutableListOf() }
    }
}
