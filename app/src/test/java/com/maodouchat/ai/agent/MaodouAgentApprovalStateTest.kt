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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 审批卡状态机：用户点「批准」时若本地 provider 已被删除/清空，旧实现直接 return，
 * pending 已清空但 ballState 仍停在 PENDING_APPROVAL——卡片消失、没有错误、也没有任何后续。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MaodouAgentApprovalStateTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        MaodouAgentService.messages.clear()
        MaodouAgentService.pendingApproval.value = null
        MaodouAgentService.ballState.value = BallState.IDLE
        MaodouAgentService.streamingText.value = ""
        MaodouAgentService.errorMessage.value = null
        mockkObject(LocalAiProviderStore)
        every { LocalAiProviderStore.activeProvider(any()) } returns null
    }

    @After
    fun tearDown() {
        unmockkObject(LocalAiProviderStore)
        MaodouAgentService.pendingApproval.value = null
        MaodouAgentService.ballState.value = BallState.IDLE
        MaodouAgentService.errorMessage.value = null
    }

    @Test
    fun `approving without a provider leaves the pending state`() {
        MaodouAgentService.pendingApproval.value = PendingAgentApproval(
            call = AgentToolCall(id = "call-1", name = "send_message", argumentsJson = "{}"),
            preview = "send a message",
        )
        MaodouAgentService.ballState.value = BallState.PENDING_APPROVAL

        MaodouAgentService.approvePending(app)

        assertNull(MaodouAgentService.pendingApproval.value)
        assertEquals(BallState.IDLE, MaodouAgentService.ballState.value)
        assertNotNull(MaodouAgentService.errorMessage.value)
    }
}
