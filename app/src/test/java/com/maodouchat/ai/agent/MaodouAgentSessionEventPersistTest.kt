package com.maodouchat.ai.agent

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ai.AiPrivacyPreferences
import com.maodouchat.core.model.BallState
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.AgentSessionEntity
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentSession
import com.maodouchat.domain.messaging.AgentSessionCodec
import com.maodouchat.domain.messaging.AgentToolCall
import com.maodouchat.domain.messaging.LocalAiCompletion
import com.maodouchat.domain.messaging.LocalAiProvider
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 第 25 轮：工具回执、失败态与审批前上下文必须落盘。
 *
 * 用真实 Room 文件库（不是内存库）：写完后另开一次连接读回，等价于进程重启后
 * `LocalAiProviderStore.loadSessions()` 看到的行。落盘走生产队列与 `upsertOneBlocking`
 * 单行增量写，不做手工快照。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class MaodouAgentSessionEventPersistTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val owner = "u-event-persist"
    private val sessionId = "s-event"
    private val otherSessionId = "s-event-other"

    private lateinit var dbFile: File
    private lateinit var database: AppDatabase
    private lateinit var persistScope: CoroutineScope
    private lateinit var mainDispatcher: kotlinx.coroutines.CoroutineDispatcher
    private lateinit var mainExecutor: java.util.concurrent.ExecutorService

    private val provider = LocalAiProvider(
        id = "p-event",
        name = "fake",
        baseUrl = "https://example.invalid/v1",
        apiKey = "k",
        model = "m",
    )

    @Before
    fun setUp() {
        mainExecutor = Executors.newSingleThreadExecutor()
        mainDispatcher = mainExecutor.asCoroutineDispatcher()
        Dispatchers.setMain(mainDispatcher)
        dbFile = File(context.cacheDir, "agent-event-persist.db").also { if (it.exists()) it.delete() }
        database = openDatabase()
        LocalAiSessionStorage.databaseProvider = { database }
        LocalAiSessionStorage.ownerProvider = { owner }
        LocalAiSessionStorage.migrate = { _, _ -> }
        LocalAiSessionStorage.writeHook = null
        MaodouAgentApprovalPersistence.databaseProvider = { database }
        MaodouAgentApprovalPersistence.ownerProvider = { owner }
        persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        MaodouAgentService.persistScope = { persistScope }
        MaodouAgentService.turnScope = { CoroutineScope(SupervisorJob() + Dispatchers.IO) }
        MaodouAgentService.resetPersistenceForTest()

        MaodouAgentService.modelComplete = MaodouAgentService.defaultModelComplete
        MaodouAgentService.executeTool = MaodouAgentService.defaultExecuteTool
        MaodouAgentService.sessions.clear()
        MaodouAgentService.messages.clear()
        MaodouAgentService.currentSessionId.value = null
        MaodouAgentService.pendingApproval.value = null
        MaodouAgentService.expiredApprovalNotice.value = false
        MaodouAgentService.ballState.value = BallState.IDLE
        MaodouAgentService.errorMessage.value = null
        MaodouAgentService.clearStreaming()

        mockkObject(LocalAiProviderStore)
        every { LocalAiProviderStore.activeProvider(any()) } returns provider
        every { LocalAiProviderStore.saveSessions(any(), any()) } returns Unit
        com.maodouchat.session.CurrentSession.override = {
            com.maodouchat.domain.messaging.SessionSnapshot(token = "t", userId = owner)
        }
        mockkObject(com.maodouchat.network.TokenManager.Companion)
        every { com.maodouchat.network.TokenManager.getInstance(any()) } returns mockk(relaxed = true) {
            every { getUserId() } returns owner
        }
        AiPrivacyPreferences.enableAllDefaults(context)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        MaodouAgentService.resetPersistenceForTest()
        MaodouAgentService.persistScope = MaodouAgentService.defaultPersistScope
        MaodouAgentService.turnScope = MaodouAgentService.defaultTurnScope
        MaodouAgentService.modelComplete = MaodouAgentService.defaultModelComplete
        MaodouAgentService.executeTool = MaodouAgentService.defaultExecuteTool
        LocalAiSessionStorage.databaseProvider = LocalAiSessionStorage.defaultDatabaseProvider
        LocalAiSessionStorage.ownerProvider = LocalAiSessionStorage.defaultOwnerProvider
        LocalAiSessionStorage.migrate = { context, ownerUserId ->
            LocalAiRoomAccess.migrateIfNeeded(context, ownerUserId)
        }
        LocalAiSessionStorage.writeHook = null
        MaodouAgentApprovalPersistence.databaseProvider = MaodouAgentApprovalPersistence.defaultDatabaseProvider
        MaodouAgentApprovalPersistence.ownerProvider = MaodouAgentApprovalPersistence.defaultOwnerProvider
        AiPrivacyPreferences.revoke(context)
        io.mockk.unmockkObject(com.maodouchat.network.TokenManager.Companion)
        com.maodouchat.session.CurrentSession.override = null
        unmockkObject(LocalAiProviderStore)
        MaodouAgentService.sessions.clear()
        MaodouAgentService.messages.clear()
        MaodouAgentService.currentSessionId.value = null
        MaodouAgentService.pendingApproval.value = null
        MaodouAgentService.expiredApprovalNotice.value = false
        MaodouAgentService.ballState.value = BallState.IDLE
        MaodouAgentService.errorMessage.value = null
        MaodouAgentService.clearStreaming()
        persistScope.cancel()
        mainExecutor.shutdownNow()
        database.close()
        dbFile.delete()
    }

    private fun openDatabase(): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, dbFile.absolutePath)
            .allowMainThreadQueries()
            .build()

    private fun seedSession(id: String = sessionId) {
        MaodouAgentService.sessions.add(
            AgentSession(id = id, title = "事件落盘", createdAt = 1L, messages = emptyList())
        )
        MaodouAgentService.switchSession(context, id)
    }

    private fun storedMessages(id: String = sessionId): List<AgentChatMessage>? {
        val row = database.agentSessionDao().sessionsForOwnerBlocking(owner).singleOrNull { it.id == id }
            ?: return null
        return AgentSessionCodec.parseSessions("[${jsonOf(row)}]").single().messages
    }

    private fun memoryMessages(): List<AgentChatMessage> = MaodouAgentService.messages.toList()

    private fun jsonOf(row: AgentSessionEntity): String =
        """{"id":"${row.id}","title":"${row.title}","createdAt":${row.createdAt},"messages":${row.messagesJson}}"""

    /**
     * RED（修前）：工具回执只在内存；turn 以审批结束（没有 AssistantFinal），
     * 队列里没有这笔写入。`awaitTurnForTest` 返回时库里只有用户那句话，
     * 或者整行都还没写出来。
     */
    @Test
    fun `tool receipt and approval context are on disk when the turn ends`() = runBlocking {
        seedSession()
        var toolDone = false
        val nextRoundStarted = CountDownLatch(1)
        val releaseNextRound = CountDownLatch(1)
        MaodouAgentService.modelComplete = { _, _, _, _ ->
            if (toolDone) {
                // 第二轮模型还没返回：此时库里必须已经有第一轮的工具回执。
                nextRoundStarted.countDown()
                releaseNextRound.await()
                LocalAiCompletion.Tools(
                    listOf(
                        AgentToolCall(
                            "call-write",
                            "send_text_message",
                            """{"chatId":"c1","text":"hi"}""",
                        )
                    ),
                    "",
                )
            } else {
                LocalAiCompletion.Tools(
                    listOf(AgentToolCall("call-read", "list_chats", "{}")),
                    "",
                )
            }
        }
        MaodouAgentService.executeTool = { _, _ ->
            toolDone = true
            "会话 A | 会话 B"
        }
        // 最后一笔写到磁盘要 60ms：turn 必须等它完成，而不是 collect 一结束就收工。
        LocalAiSessionStorage.writeHook = { Thread.sleep(60) }

        MaodouAgentService.send(context, "看看会话再发")
        assertTrue("第二轮模型必须已经开始等待", nextRoundStarted.await(5, TimeUnit.SECONDS))
        // 关键断言：turn 还没结束（审批卡尚未出现），工具回执自己那笔写已经落盘。
        awaitCondition(
            message = "ToolFinished 必须自己落盘，而不是等后续事件顺带写",
            timeoutMs = 3_000,
        ) { storedMessages()?.any { it.role == "tool" } == true }
        val midway = storedMessages()
        assertNotNull(midway)
        // 工具回执必须与 assistant(tool_calls) 成对落盘，否则回放时是孤立 tool 行。
        assertEquals(listOf("user", "assistant", "tool"), midway!!.map { it.role })
        assertEquals("call-read", midway[1].toolCalls.single().id)
        assertEquals("会话 A | 会话 B", midway[2].content)
        assertEquals("call-read", midway[2].toolCallId)
        assertNull(
            "第二轮模型返回之前不应有审批行",
            database.agentPendingApprovalDao().byId(owner, "call-write"),
        )
        releaseNextRound.countDown()
        MaodouAgentService.awaitTurnForTest()

        val stored = storedMessages()
        assertNotNull("turn 结束时该会话必须已经有库行", stored)
        assertEquals(
            "内存与库里的角色顺序必须一致",
            memoryMessages().map { it.role },
            stored!!.map { it.role },
        )
        assertEquals("工具回执必须落盘", "tool", stored[2].role)
        assertEquals("会话 A | 会话 B", stored[2].content)
        assertEquals("call-read", stored[2].toolCallId)
        assertEquals("list_chats", stored[2].toolName)
        assertNotNull(
            "审批卡本身仍要落库，且它发生在工具回执之后",
            database.agentPendingApprovalDao().byId(owner, "call-write"),
        )
    }

    /**
     * 边界：同 turn 连续 3 个只读工具 + 最终回复，落库条数/顺序与内存完全一致。
     */
    @Test
    fun `three tool receipts keep their order and count at turn end`() = runBlocking {
        seedSession()
        var round = 0
        MaodouAgentService.modelComplete = { _, _, _, _ ->
            round++
            if (round == 1) {
                LocalAiCompletion.Tools(
                    listOf(
                        AgentToolCall("c1", "list_chats", "{}"),
                        AgentToolCall("c2", "get_chat_history", """{"chatId":"a"}"""),
                        AgentToolCall("c3", "search_messages", """{"query":"hi"}"""),
                    ),
                    "",
                )
            } else {
                LocalAiCompletion.Text("收尾")
            }
        }
        MaodouAgentService.executeTool = { name, _ -> "结果:$name" }

        MaodouAgentService.send(context, "跑三个只读工具")
        MaodouAgentService.awaitTurnForTest()

        val memory = memoryMessages()
        val stored = storedMessages()
        assertNotNull(stored)
        assertEquals(
            listOf("user", "assistant", "tool", "assistant", "tool", "assistant", "tool", "assistant"),
            memory.map { it.role },
        )
        assertEquals(memory.map { it.role }, stored!!.map { it.role })
        assertEquals(memory.map { it.content }, stored.map { it.content })
        assertEquals(listOf("c1", "c2", "c3"), stored.filter { it.role == "tool" }.map { it.toolCallId })
    }

    /**
     * 第 2 项：turn 只有一个 ToolFinished、没有 AssistantFinal；
     * `awaitTurnForTest()` 返回时该回执必须在库里。
     */
    @Test
    fun `turn ending on a tool receipt has that receipt on disk when it completes`() = runBlocking {
        seedSession()
        var executed = false
        MaodouAgentService.modelComplete = { _, _, _, _ ->
            // 第二轮直接报错：turn 以「工具回执之后失败」结束，没有 AssistantFinal。
            if (executed) LocalAiCompletion.Error("模型挂了") else LocalAiCompletion.Tools(
                listOf(AgentToolCall("call-only", "list_chats", "{}")),
                "",
            )
        }
        MaodouAgentService.executeTool = { _, _ ->
            executed = true
            "只有工具回执"
        }
        LocalAiSessionStorage.writeHook = { Thread.sleep(30) }

        MaodouAgentService.send(context, "只跑一个工具")
        MaodouAgentService.awaitTurnForTest()

        val stored = storedMessages()
        assertNotNull(stored)
        assertEquals(
            "turn 以 Failed 结束，但工具回执必须留在库里",
            listOf("user", "assistant", "tool"),
            stored!!.map { it.role },
        )
        assertEquals("工具回执必须带参数配对", "call-only", stored[1].toolCalls.single().id)
        assertEquals("只有工具回执", stored[2].content)
        assertEquals("call-only", stored[2].toolCallId)
    }

    /**
     * 第 2 项收尾保证：turn 的 `finally` 必须把队列清空后才算结束。
     *
     * 数写钩子完成次数：user 一条、tool 一条、Failed 一条，共 3 笔；
     * 若去掉 `finally { awaitIdle() }`，`awaitTurnForTest()` 会在慢写完成前返回，
     * 这里数到 2 或更少而红。
     */
    @Test
    fun `turn finalizer drains every queued write before completing`() = runBlocking {
        seedSession()
        val writesDone = AtomicInteger(0)
        LocalAiSessionStorage.writeHook = {
            Thread.sleep(25)
            writesDone.incrementAndGet()
        }
        var executed = false
        MaodouAgentService.modelComplete = { _, _, _, _ ->
            if (executed) {
                LocalAiCompletion.Error("收尾失败")
            } else {
                LocalAiCompletion.Tools(
                    listOf(AgentToolCall("call-final", "list_chats", "{}")),
                    "",
                )
            }
        }
        MaodouAgentService.executeTool = { _, _ ->
            executed = true
            "工具结果"
        }

        MaodouAgentService.send(context, "跑一个工具再失败")
        MaodouAgentService.awaitTurnForTest()

        val stored = storedMessages()
        assertNotNull(stored)
        assertEquals(listOf("user", "assistant", "tool"), stored!!.map { it.role })
        assertEquals("工具结果", stored[2].content)
        assertEquals(
            "turn 结束前必须把 user、assistant(tool_calls)、tool、Failed 四笔写全部落完",
            4,
            writesDone.get(),
        )
    }

    /**
     * RED（修前）：失败前半截 assistant 文本只在流式缓冲里，进程被杀后什么都不剩。
     * 这里在 Failed 后立刻 cancelTurn，断言落盘是「内存最终态」，不是半截快照。
     */
    @Test
    fun `failed turn persists partial assistant before an immediate cancel`() = runBlocking {
        seedSession()
        MaodouAgentService.modelComplete = { _, _, _, _ ->
            MaodouAgentService.onTextDelta("半截回答")
            LocalAiCompletion.Error("上游 502")
        }
        LocalAiSessionStorage.writeHook = { Thread.sleep(40) }

        MaodouAgentService.send(context, "这个问题会失败")
        // 等 Failed 真正被处理（错误横幅出现）后再点停止，避免测试与事件循环竞态。
        awaitCondition { MaodouAgentService.errorMessage.value == "上游 502" }
        MaodouAgentService.cancelTurn()
        MaodouAgentService.awaitPendingPersists()

        val stored = storedMessages()
        assertNotNull(stored)
        assertEquals(
            "失败前已产生的 assistant 内容必须落盘",
            listOf("user", "assistant"),
            stored!!.map { it.role },
        )
        assertEquals("半截回答", stored[1].content)
        assertEquals("落库必须是取消后的内存最终态", memoryMessages().map { it.content }, stored.map { it.content })
        assertEquals(BallState.IDLE, MaodouAgentService.ballState.value)
        assertFalse("取消后不能还挂着流式态", MaodouAgentService.hasStreaming.value)
    }

    private suspend fun awaitCondition(
        message: String = "等待条件超时",
        timeoutMs: Long = 5_000,
        condition: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (System.nanoTime() < deadline) {
            if (condition()) return
            kotlinx.coroutines.delay(1)
        }
        assertTrue(message, condition())
    }

    /**
     * 边界：工具回执的在途写不能因为切会话而落到新会话。
     */
    @Test
    fun `in-flight tool write is not rerouted to the switched session`() = runBlocking {
        seedSession()
        MaodouAgentService.sessions.add(
            AgentSession(id = otherSessionId, title = "另一个", createdAt = 2L, messages = emptyList())
        )
        var round = 0
        MaodouAgentService.modelComplete = { _, _, _, _ ->
            round++
            if (round == 1) {
                LocalAiCompletion.Tools(
                    listOf(AgentToolCall("call-a", "list_chats", "{}")),
                    "",
                )
            } else {
                LocalAiCompletion.Error("后面失败")
            }
        }
        MaodouAgentService.executeTool = { _, _ -> "旧会话工具结果" }
        val starts = AtomicInteger(0)
        val blockedWriteStarted = CountDownLatch(1)
        val releaseWrite = CountDownLatch(1)
        LocalAiSessionStorage.writeHook = {
            // 第 1 笔 user、第 2 笔 assistant(tool_calls) 都不拦；拦第 3 笔工具回执，
            // 让「在途写」正好是这条结果行。
            if (starts.getAndIncrement() >= 2) {
                blockedWriteStarted.countDown()
                releaseWrite.await()
            }
        }

        MaodouAgentService.send(context, "旧会话的问题")
        // 第一笔是 user 消息；第二笔是工具回执，卡在写钩子里时切走。
        assertTrue(
            "工具回执的写必须先开始",
            blockedWriteStarted.await(5, TimeUnit.SECONDS),
        )
        MaodouAgentService.switchSession(context, otherSessionId)
        MaodouAgentService.cancelTurn()
        releaseWrite.countDown()
        MaodouAgentService.awaitTurnForTest()
        MaodouAgentService.awaitPendingPersists()

        val old = storedMessages(sessionId)
        assertNotNull("旧会话必须有库行", old)
        assertEquals(
            "旧会话里必须有工具回执",
            "旧会话工具结果",
            old!!.single { it.role == "tool" }.content,
        )
        val wrong = storedMessages(otherSessionId)
        assertNull("没有给新会话入队任何写，不应出现新会话行", wrong)
    }

    /**
     * awaitIdle 不允许忙等：慢写期间不能反复 `delay` 轮询。
     *
     * 实现用完成信号挂起等待；回退成 `while (pending > 0) delay(1)` 时
     * [MaodouAgentService.awaitIdleWaitCallsForTest] 会随毫秒数增长。
     */
    @Test
    fun `await idle suspends on the write signal instead of polling with delay`() = runBlocking {
        seedSession()
        MaodouAgentService.messages.add(AgentChatMessage(role = "assistant", content = "慢写"))
        LocalAiSessionStorage.writeHook = { Thread.sleep(40) }

        val started = System.nanoTime()
        val write = MaodouAgentService.persistForTest(context)
        MaodouAgentService.awaitPendingPersists()
        write.await()
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)

        assertTrue("awaitIdle 必须真的等到写入完成，实际 ${elapsedMs}ms", elapsedMs >= 30)
        assertTrue(
            "awaitIdle 不应靠 delay 轮询；把 40ms 慢写拆成了这么多次挂起等待：${MaodouAgentService.awaitIdleWaitCallsForTest()}",
            MaodouAgentService.awaitIdleWaitCallsForTest() <= 2,
        )
        val stored = storedMessages()
        assertEquals("慢写", stored!!.single().content)
    }

    /**
     * 第 27 轮：带工具的同一请求流式增量必须真的进到 service 的流式缓冲与 `streamingText`。
     * 修前 `onDelta` 恒为 null，首轮必须整段返回，`streamingText` 直到终稿都还是空串。
     */
    @Test
    fun `stream deltas reach streaming text before the final answer`() = runBlocking {
        seedSession()
        val deltaSent = CountDownLatch(1)
        val releaseFinal = CountDownLatch(1)
        var calls = 0
        var first = true
        var sawSinkOnToolRound = false
        MaodouAgentService.modelComplete = { _, _, tools, onDelta ->
            calls++
            if (first) sawSinkOnToolRound = tools != null && onDelta != null
            when {
                first -> {
                    first = false
                    LocalAiCompletion.Tools(
                        listOf(AgentToolCall("call-read", "list_chats", "{}")),
                        ""
                    )
                }
                else -> {
                    onDelta?.invoke("流式增量")
                    deltaSent.countDown()
                    releaseFinal.await(5, TimeUnit.SECONDS)
                    LocalAiCompletion.Text("流式增量")
                }
            }
        }
        MaodouAgentService.executeTool = { _, _ -> "会话 A" }

        MaodouAgentService.send(context, "列出会话再回答")
        awaitCondition(
            message = "首轮带工具也必须给 onDelta，否则第二段又得整段等",
            timeoutMs = 3_000,
        ) { sawSinkOnToolRound }
        assertTrue("最终答复请求必须真的调用 onDelta", deltaSent.await(5, TimeUnit.SECONDS))
        awaitCondition(
            message = "onDelta 必须经 service 追加到 streamingText，UI 才看得到增量",
            timeoutMs = 3_000,
        ) { MaodouAgentService.streamingText.value.contains("流式增量") }
        releaseFinal.countDown()
        MaodouAgentService.awaitTurnForTest()

        assertEquals("一次提问只能有一次模型调用", 2, calls)
        assertEquals("流式增量", MaodouAgentService.messages.last().content)
        assertEquals("", MaodouAgentService.streamingText.value)
        assertFalse(MaodouAgentService.hasStreaming.value)
    }

    /**
     * 半截流式文本不能带进下一轮：开新 turn 前必须先清空缓冲。
     * 本轮以审批卡收尾（没有 AssistantFinal），若不清空，`NeedsApproval.flush()`
     * 会把上一轮残留文本发布到界面。
     */
    @Test
    fun `previous partial streaming text is cleared before a new turn`() = runBlocking {
        seedSession()
        MaodouAgentService.onTextDelta("上一轮半截")

        var round = 0
        MaodouAgentService.modelComplete = { _, _, _, _ ->
            round++
            when (round) {
                1 -> LocalAiCompletion.Tools(
                    listOf(AgentToolCall("call-read", "list_chats", "{}")),
                    ""
                )
                else -> LocalAiCompletion.Tools(
                    listOf(AgentToolCall("call-write", "send_text_message", """{"chatId":"c1","text":"hi"}""")),
                    ""
                )
            }
        }
        MaodouAgentService.executeTool = { _, _ -> "会话 A" }

        MaodouAgentService.send(context, "先读再发")
        MaodouAgentService.awaitTurnForTest()

        assertTrue(
            "审批卡出现说明本轮结束",
            MaodouAgentService.messages.any { it.role == "tool" },
        )
        assertEquals("残留的流式文本必须被清掉", "", MaodouAgentService.streamingText.value)
        assertFalse(MaodouAgentService.hasStreaming.value)
    }
}
