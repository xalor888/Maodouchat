package com.maodouchat.ai.agent

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ai.AiPrivacyPreferences
import com.maodouchat.core.model.BallState
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentOverlayMode
import com.maodouchat.domain.messaging.AgentSession
import com.maodouchat.domain.messaging.AgentToolCall
import com.maodouchat.domain.messaging.LocalAiCompletion
import com.maodouchat.domain.messaging.LocalAiProvider
import com.maodouchat.domain.messaging.PendingAgentApproval
import com.maodouchat.domain.messaging.SessionSnapshot
import com.maodouchat.network.TokenManager
import com.maodouchat.session.CurrentSession
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * P0-08：A 账号的会话/待审批不能跨到 B，A 的在途轮次也不能借 B 的令牌继续执行工具。
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MaodouAgentAccountSwitchTest {

    private val context: Application = ApplicationProvider.getApplicationContext()
    private val provider = LocalAiProvider(
        id = "p-switch",
        name = "fake",
        baseUrl = "https://example.invalid/v1",
        apiKey = "k",
        model = "m",
    )

    private lateinit var turnScope: CoroutineScope
    private var tokenOwner = OWNER_A

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        turnScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        MaodouAgentService.turnScope = { turnScope }
        MaodouAgentService.persistScope = { null }
        MaodouAgentService.resetForAccountChange()
        becomeAccount(OWNER_A, "token-a")

        val tokenManager = mockk<TokenManager>(relaxed = true)
        every { tokenManager.getUserId() } answers { tokenOwner }
        mockkObject(TokenManager.Companion)
        every { TokenManager.getInstance(any()) } returns tokenManager
        mockkObject(LocalAiProviderStore)
        every { LocalAiProviderStore.activeProvider(any()) } returns provider
        every { LocalAiProviderStore.saveSessions(any(), any()) } returns Unit
        AiPrivacyPreferences.enableAllDefaults(context)
    }

    @After
    fun tearDown() {
        MaodouAgentService.resetForAccountChange()
        MaodouAgentService.modelComplete = MaodouAgentService.defaultModelComplete
        MaodouAgentService.executeTool = MaodouAgentService.defaultExecuteTool
        MaodouAgentService.turnScope = MaodouAgentService.defaultTurnScope
        MaodouAgentService.persistScope = MaodouAgentService.defaultPersistScope
        unmockkObject(LocalAiProviderStore)
        unmockkObject(TokenManager.Companion)
        CurrentSession.override = null
        AiPrivacyPreferences.revoke(context)
        turnScope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `init for B reloads history instead of keeping A sessions in memory`() {
        every { LocalAiProviderStore.overlayMode(any()) } returns AgentOverlayMode.DISABLED
        becomeAccount(OWNER_A, "token-a")
        every { LocalAiProviderStore.loadSessions(any()) } returns listOf(
            AgentSession(
                id = "s-a",
                title = "A 的会话",
                createdAt = 1L,
                messages = listOf(AgentChatMessage(role = "user", content = "A 的秘密")),
            ),
        )
        MaodouAgentService.init(context)
        assertEquals(listOf("s-a"), MaodouAgentService.sessions.map { it.id })

        becomeAccount(OWNER_B, "token-b")
        every { LocalAiProviderStore.loadSessions(any()) } returns listOf(
            AgentSession(id = "s-b", title = "B 的会话", createdAt = 2L, messages = emptyList()),
        )
        MaodouAgentService.init(context)

        assertEquals(
            "B 的 init 不得因 sessions 非空而跳过加载 A 的历史",
            listOf("s-b"),
            MaodouAgentService.sessions.map { it.id },
        )
    }

    @Test
    fun `account switch clears A sessions messages and pending approval`() {
        val session = AgentSession(
            id = "s-a",
            title = "A 的会话",
            createdAt = 1L,
            messages = listOf(AgentChatMessage(role = "user", content = "A 的秘密")),
        )
        MaodouAgentService.sessions.add(session)
        MaodouAgentService.currentSessionId.value = session.id
        MaodouAgentService.messages.addAll(session.messages)
        MaodouAgentService.pendingApproval.value = PendingAgentApproval(
            call = AgentToolCall(id = "call-a", name = "send_text_message", argumentsJson = "{}"),
            preview = "A 的待审批",
        )
        MaodouAgentService.ballState.value = BallState.PENDING_APPROVAL
        MaodouAgentService.onTextDelta("A 正在流式输出")

        MaodouAgentService.resetForAccountChange()

        assertTrue("换号后不得保留上一账号的会话", MaodouAgentService.sessions.isEmpty())
        assertTrue("换号后不得保留上一账号的消息", MaodouAgentService.messages.isEmpty())
        assertNull("换号后不得保留上一账号的待审批", MaodouAgentService.pendingApproval.value)
        assertEquals(BallState.IDLE, MaodouAgentService.ballState.value)
        assertEquals("", MaodouAgentService.streamingText.value)
        assertFalse(MaodouAgentService.hasStreaming.value)
        assertNull(MaodouAgentService.currentSessionId.value)
    }

    @Test
    fun `in flight turn from A cannot execute tools after token switches to B`() = runBlocking {
        val modelEntered = CompletableDeferred<Unit>()
        val releaseModel = CompletableDeferred<Unit>()
        val modelCalls = AtomicInteger(0)
        MaodouAgentService.modelComplete = { _, _, _, _ ->
            if (modelCalls.getAndIncrement() == 0) {
                modelEntered.complete(Unit)
                releaseModel.await()
                LocalAiCompletion.Tools(
                    calls = listOf(AgentToolCall(id = "call-list", name = "list_chats", argumentsJson = "{}")),
                    content = "",
                )
            } else {
                LocalAiCompletion.Text("不应走到这里")
            }
        }
        val executions = AtomicInteger(0)
        MaodouAgentService.executeTool = { _, _ ->
            executions.incrementAndGet()
            "[]"
        }
        MaodouAgentService.sessions.add(
            AgentSession(id = "s-a", title = "A 的会话", createdAt = 1L, messages = emptyList()),
        )
        MaodouAgentService.switchSession(context, "s-a")

        MaodouAgentService.send(context, "A 的问题")
        withTimeout(5_000) { modelEntered.await() }

        becomeAccount(OWNER_B, "token-b")
        releaseModel.complete(Unit)
        MaodouAgentService.awaitTurnForTest()

        assertEquals("旧轮次不得借用新账号令牌执行工具", 0, executions.get())
        assertFalse(
            "B 的会话里不得出现 A 轮次的工具回执",
            MaodouAgentService.messages.any { it.role == "tool" },
        )
    }

    @Test
    fun `queued A persistence never runs after switching to B`() = runBlocking {
        val executor = Executors.newSingleThreadExecutor()
        val dispatcher = executor.asCoroutineDispatcher()
        val persistScope = CoroutineScope(SupervisorJob() + dispatcher)
        MaodouAgentService.persistScope = { persistScope }
        val blockerStarted = CountDownLatch(1)
        val releaseBlocker = CountDownLatch(1)
        persistScope.launch {
            blockerStarted.countDown()
            releaseBlocker.await()
        }
        assertTrue("落盘线程必须先被占住", blockerStarted.await(5, TimeUnit.SECONDS))
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        LocalAiSessionStorage.databaseProvider = { database }
        LocalAiSessionStorage.ownerProvider = { tokenOwner }
        LocalAiSessionStorage.migrate = { _, _ -> }
        try {
            val session = AgentSession(
                id = "s-a",
                title = "A 的会话",
                createdAt = 1L,
                messages = listOf(AgentChatMessage(role = "user", content = "A 的秘密")),
            )
            MaodouAgentService.sessions.add(session)
            MaodouAgentService.currentSessionId.value = "s-a"
            MaodouAgentService.messages.addAll(session.messages)

            val write = MaodouAgentService.persistForTest(context)
            // 落盘还排在单线程落盘队列里，尚未真正执行；此时切到 B。
            becomeAccount(OWNER_B, "token-b")
            releaseBlocker.countDown()
            withTimeout(5_000) { write.await() }

            assertTrue(
                "A 的落盘不得在切到 B 后写进 B 的 agent_sessions",
                database.agentSessionDao().sessionsForOwnerBlocking(OWNER_B).isEmpty(),
            )
        } finally {
            persistScope.cancel()
            executor.shutdownNow()
            database.close()
            LocalAiSessionStorage.databaseProvider = LocalAiSessionStorage.defaultDatabaseProvider
            LocalAiSessionStorage.ownerProvider = LocalAiSessionStorage.defaultOwnerProvider
            LocalAiSessionStorage.migrate = { context, ownerUserId ->
                LocalAiRoomAccess.migrateIfNeeded(context, ownerUserId)
            }
        }
    }

    @Test
    fun `A B A init keeps each account partition isolated`() {
        every { LocalAiProviderStore.overlayMode(any()) } returns AgentOverlayMode.DISABLED
        every { LocalAiProviderStore.loadSessions(any()) } answers {
            when (tokenOwner) {
                OWNER_A -> listOf(
                    AgentSession(
                        id = "s-a",
                        title = "A 的会话",
                        createdAt = 1L,
                        messages = listOf(AgentChatMessage(role = "user", content = "A 的秘密")),
                    ),
                )
                OWNER_B -> listOf(
                    AgentSession(id = "s-b", title = "B 的会话", createdAt = 2L, messages = emptyList()),
                )
                else -> emptyList()
            }
        }

        becomeAccount(OWNER_A, "token-a")
        MaodouAgentService.init(context)
        assertEquals(listOf("s-a"), MaodouAgentService.sessions.map { it.id })
        MaodouAgentService.pendingApproval.value = PendingAgentApproval(
            call = AgentToolCall(id = "call-a", name = "send_text_message", argumentsJson = "{}"),
            preview = "A 的待审批",
        )

        MaodouAgentService.resetForAccountChange()
        assertTrue(MaodouAgentService.sessions.isEmpty())
        assertTrue(MaodouAgentService.messages.isEmpty())
        assertNull(MaodouAgentService.pendingApproval.value)

        becomeAccount(OWNER_B, "token-b")
        MaodouAgentService.init(context)
        assertEquals(listOf("s-b"), MaodouAgentService.sessions.map { it.id })
        assertTrue(MaodouAgentService.sessions.none { it.id == "s-a" })
        assertTrue(MaodouAgentService.messages.none { it.content.contains("A 的秘密") })
        assertNull(MaodouAgentService.pendingApproval.value)

        MaodouAgentService.resetForAccountChange()
        becomeAccount(OWNER_A, "token-a")
        MaodouAgentService.init(context)
        assertEquals(listOf("s-a"), MaodouAgentService.sessions.map { it.id })
        assertTrue(MaodouAgentService.messages.none { it.content.contains("B") })
    }

    @Test
    fun `resetForAccountChange is idempotent`() {
        MaodouAgentService.sessions.add(
            AgentSession(id = "s-a", title = "A 的会话", createdAt = 1L, messages = emptyList()),
        )
        MaodouAgentService.currentSessionId.value = "s-a"
        MaodouAgentService.pendingApproval.value = PendingAgentApproval(
            call = AgentToolCall(id = "call-a", name = "send_text_message", argumentsJson = "{}"),
            preview = "A 的待审批",
        )
        MaodouAgentService.onTextDelta("A 正在流式输出")

        MaodouAgentService.resetForAccountChange()
        MaodouAgentService.resetForAccountChange()

        assertTrue(MaodouAgentService.sessions.isEmpty())
        assertTrue(MaodouAgentService.messages.isEmpty())
        assertNull(MaodouAgentService.pendingApproval.value)
        assertEquals(BallState.IDLE, MaodouAgentService.ballState.value)
        assertEquals("", MaodouAgentService.streamingText.value)
    }

    private fun becomeAccount(ownerUserId: String, token: String) {
        tokenOwner = ownerUserId
        CurrentSession.override = { SessionSnapshot(token = token, userId = ownerUserId) }
    }

    private companion object {
        const val OWNER_A = "u-account-a"
        const val OWNER_B = "u-account-b"
    }
}
