package com.maodouchat.ai.agent

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.BallState
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.domain.messaging.AgentSession
import com.maodouchat.domain.messaging.AgentSessionEngine
import com.maodouchat.domain.messaging.AgentToolCall
import com.maodouchat.domain.messaging.AgentTurnEvent
import com.maodouchat.domain.messaging.LocalAiCompletion
import com.maodouchat.domain.messaging.LocalAiProvider
import com.maodouchat.domain.messaging.PendingAgentApproval
import com.maodouchat.domain.messaging.SessionSnapshot
import com.maodouchat.session.CurrentSession
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 非恢复路径的批准端到端：内存态 pending → `approvePending` → 注入的
 * `executeTool` 真的被调用一次 → 结果以 `toolCallId` 对应的回执写回
 * `messages` → `ballState` 回到 IDLE。
 *
 * 第 14 轮的 `MaodouAgentApprovalCardTest` 只证明按钮回调；这里从 service
 * 入口走完整轮次，模型与工具都替换为假实现，不触碰网络和真实聊天。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MaodouAgentApprovalEndToEndTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var database: AppDatabase

    private val owner = "u-e2e"
    private val sessionId = "s-e2e-approval"
    private val callId = "call-e2e"

    private val provider = LocalAiProvider(
        id = "p-e2e",
        name = "fake",
        baseUrl = "https://example.invalid/v1",
        apiKey = "k",
        model = "m",
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        MaodouAgentApprovalPersistence.databaseProvider = { database }
        MaodouAgentApprovalPersistence.ownerProvider = { owner }
        MaodouAgentService.sessions.clear()
        MaodouAgentService.messages.clear()
        MaodouAgentService.currentSessionId.value = null
        MaodouAgentService.pendingApproval.value = null
        MaodouAgentService.expiredApprovalNotice.value = false
        MaodouAgentService.ballState.value = BallState.IDLE
        MaodouAgentService.errorMessage.value = null
        MaodouAgentService.turnScope = { CoroutineScope(UnconfinedTestDispatcher()) }
        CurrentSession.override = { SessionSnapshot(token = "t-e2e", userId = owner) }
        mockkObject(LocalAiProviderStore)
        every { LocalAiProviderStore.activeProvider(any()) } returns provider
        every { LocalAiProviderStore.saveSessions(any(), any()) } returns Unit
    }

    @After
    fun tearDown() {
        MaodouAgentService.turnScope = MaodouAgentService.defaultTurnScope
        MaodouAgentService.modelComplete = MaodouAgentService.defaultModelComplete
        MaodouAgentService.executeTool = MaodouAgentService.defaultExecuteTool
        MaodouAgentApprovalPersistence.databaseProvider = MaodouAgentApprovalPersistence.defaultDatabaseProvider
        MaodouAgentApprovalPersistence.ownerProvider = MaodouAgentApprovalPersistence.defaultOwnerProvider
        MaodouAgentService.sessions.clear()
        MaodouAgentService.messages.clear()
        MaodouAgentService.currentSessionId.value = null
        MaodouAgentService.pendingApproval.value = null
        MaodouAgentService.expiredApprovalNotice.value = false
        MaodouAgentService.ballState.value = BallState.IDLE
        MaodouAgentService.errorMessage.value = null
        CurrentSession.override = null
        unmockkObject(LocalAiProviderStore)
        Dispatchers.resetMain()
        database.close()
    }

    @Test
    fun approvingExecutesToolWritesReceiptAndReturnsIdle() = runBlocking {
        MaodouAgentService.currentSessionId.value = sessionId
        MaodouAgentService.sessions.add(
            AgentSession(
                id = sessionId,
                title = "端到端批准",
                createdAt = 1L,
                messages = emptyList(),
            )
        )
        val call = AgentToolCall(
            id = callId,
            name = "send_text_message",
            argumentsJson = """{"chatId":"c-1","text":"晚上见"}""",
        )

        var executedName: String? = null
        var executedArgs: String? = null
        MaodouAgentService.executeTool = { name, args ->
            executedName = name
            executedArgs = args
            "Queued m_1"
        }
        // 先让真实引擎走一轮 NEED_USER：一次性审批凭证由引擎签发，service 再消费它。
        val pending = AgentSessionEngine(
            complete = { _, _, _, _ -> LocalAiCompletion.Tools(listOf(call), "") },
            executeTool = { _, _ -> "unused" },
        ).runTurn(provider, emptyList(), "晚上见", null)
            .first { it is AgentTurnEvent.NeedsApproval } as AgentTurnEvent.NeedsApproval
        MaodouAgentService.pendingApproval.value = pending.pending
        MaodouAgentService.ballState.value = BallState.PENDING_APPROVAL
        MaodouAgentService.modelComplete = { _, _, _, _ -> LocalAiCompletion.Text("已排队") }

        MaodouAgentService.approvePending(context)

        assertEquals("工具必须真的被执行一次", "send_text_message", executedName)
        assertTrue("工具参数必须原样传下去", executedArgs!!.contains("\"chatId\":\"c-1\""))
        val receipt = MaodouAgentService.messages.single { it.role == "tool" }
        assertEquals("call-e2e", receipt.toolCallId)
        assertEquals("send_text_message", receipt.toolName)
        assertEquals("Queued m_1", receipt.content)
        assertEquals("已排队", MaodouAgentService.messages.last().content)
        assertEquals(BallState.IDLE, MaodouAgentService.ballState.value)
        assertNull(MaodouAgentService.pendingApproval.value)
        assertNull(MaodouAgentService.errorMessage.value)
        assertNull(database.agentPendingApprovalDao().byId(owner, callId))
        // 批准后同一 id 不得再被拒绝出第二条回执（卡片已消费）。
        MaodouAgentService.settleRejected(
            context,
            PendingAgentApproval(
                call = call,
                preview = "给 c-1 发送「晚上见」",
            )
        )
        assertEquals(
            1,
            MaodouAgentService.messages.count { it.role == "tool" && it.toolCallId == callId },
        )
    }
}
