package com.maodouchat.ai.agent

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.BallState
import com.maodouchat.domain.messaging.AgentToolCall
import com.maodouchat.domain.messaging.PendingAgentApproval
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 审批动作的幂等性：同一张卡被连点两次，只能生效一次。
 *
 * UI 侧卡片在回调后立即消失，但「消失」要等下一帧重组；同一帧内的第二次点击
 * 仍会打到 `approvePending`/`rejectPending`。守卫在 service：先取走 pending，
 * 之后 `pendingApproval.value ?: return` 让第二次点击成为空操作。
 * 这里从 service 入口证明它，不依赖 UI 时序。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MaodouAgentApprovalIdempotencyTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        MaodouAgentService.sessions.clear()
        MaodouAgentService.messages.clear()
        MaodouAgentService.currentSessionId.value = null
        MaodouAgentService.pendingApproval.value = null
        MaodouAgentService.ballState.value = BallState.IDLE
        MaodouAgentService.streamingText.value = ""
        MaodouAgentService.errorMessage.value = null
    }

    @After
    fun tearDown() {
        MaodouAgentService.pendingApproval.value = null
        MaodouAgentService.ballState.value = BallState.IDLE
        MaodouAgentService.errorMessage.value = null
    }

    private fun pending(callId: String) = PendingAgentApproval(
        call = AgentToolCall(id = callId, name = "send_text_message", argumentsJson = "{}"),
        preview = "发送一条消息",
    )

    @Test
    fun rejectingTwiceAddsOnlyOneToolReceipt() {
        MaodouAgentService.pendingApproval.value = pending("call-reject")
        MaodouAgentService.ballState.value = BallState.PENDING_APPROVAL

        MaodouAgentService.rejectPending(app)
        MaodouAgentService.rejectPending(app)

        // 拒绝也写成对历史：assistant(tool_calls) + tool 结果，重复拒绝不再追加第二条。
        assertEquals(2, MaodouAgentService.messages.size)
        assertEquals("assistant", MaodouAgentService.messages[0].role)
        assertEquals("call-reject", MaodouAgentService.messages[0].toolCalls.single().id)
        assertEquals("tool", MaodouAgentService.messages[1].role)
        assertEquals("call-reject", MaodouAgentService.messages[1].toolCallId)
        assertNull(MaodouAgentService.pendingApproval.value)
        assertEquals(BallState.IDLE, MaodouAgentService.ballState.value)
    }

    @Test
    fun approvingTwiceLooksUpTheProviderOnlyOnce() {
        mockkObject(LocalAiProviderStore)
        try {
            every { LocalAiProviderStore.activeProvider(any()) } returns null
            MaodouAgentService.pendingApproval.value = pending("call-approve")
            MaodouAgentService.ballState.value = BallState.PENDING_APPROVAL

            MaodouAgentService.approvePending(app)
            MaodouAgentService.approvePending(app)

            verify(exactly = 1) { LocalAiProviderStore.activeProvider(any()) }
            assertNull(MaodouAgentService.pendingApproval.value)
            assertEquals(BallState.IDLE, MaodouAgentService.ballState.value)
        } finally {
            unmockkObject(LocalAiProviderStore)
        }
    }
}
