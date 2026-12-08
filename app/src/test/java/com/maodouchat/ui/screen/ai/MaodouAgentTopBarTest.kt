package com.maodouchat.ui.screen.ai

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.R
import com.maodouchat.ai.agent.MaodouAgentService
import com.maodouchat.ai.agent.MaodouAgentSessionDeletion
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/**
 * AI 顶栏：返回、新建会话、更多菜单（读取记录 / 删除会话）与运行状态文案。
 * 这些都是「一次点击改变全局状态」的入口，此前没有直接交互断言。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MaodouAgentTopBarTest {

    @get:Rule
    val compose = createComposeRule()

    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun str(id: Int): String = context.getString(id)

    @Test
    fun backButtonCallsOnBack() {
        var backs = 0
        compose.setContent { AgentTopBar(running = false, onBack = { backs++ }) }

        compose.onNodeWithContentDescription(str(R.string.common_back)).performClick()
        compose.runOnIdle { assertEquals(1, backs) }
    }

    @Test
    fun statusCopyFollowsRunningState() {
        var running by mutableStateOf(false)
        compose.setContent { AgentTopBar(running = running, onBack = {}) }

        compose.onNodeWithText(str(R.string.ai_status_online)).assertIsDisplayed()

        compose.runOnIdle { running = true }
        compose.waitForIdle()
        compose.onNodeWithText(str(R.string.ai_status_thinking)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ai_status_online)).assertDoesNotExist()
    }

    @Test
    fun newSessionButtonStartsASessionAndToasts() {
        mockkObject(MaodouAgentService)
        try {
            compose.setContent { AgentTopBar(running = false, onBack = {}) }

            compose.onNodeWithContentDescription(str(R.string.agent_new_session)).performClick()

            compose.runOnIdle {
                verify(exactly = 1) { MaodouAgentService.newSession(any()) }
                assertEquals(str(R.string.ai_session_started), ShadowToast.getTextOfLatestToast())
            }
        } finally {
            unmockkObject(MaodouAgentService)
        }
    }

    @Test
    fun moreMenuOpensTheAuditDialog() {
        compose.setContent { AgentTopBar(running = false, onBack = {}) }

        compose.onNodeWithContentDescription(str(R.string.agent_more_actions)).performClick()
        compose.onNodeWithText(str(R.string.ai_audit_title)).performClick()

        compose.onNodeWithText(str(R.string.ai_audit_title)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ai_audit_subtitle)).assertIsDisplayed()
    }

    @Test
    fun moreMenuOpensTheUnreadDigest() {
        var opens = 0
        compose.setContent {
            AgentTopBar(running = false, onBack = {}, onOpenUnreadDigest = { opens++ })
        }

        compose.onNodeWithContentDescription(str(R.string.agent_more_actions)).performClick()
        compose.onNodeWithText(str(R.string.ai_unread_digest_action)).performClick()

        compose.runOnIdle { assertEquals(1, opens) }
    }

    @Test
    fun moreMenuOpensTheDeleteConfirmation() {
        compose.setContent { AgentTopBar(running = false, onBack = {}) }

        compose.onNodeWithContentDescription(str(R.string.agent_more_actions)).performClick()
        compose.onNodeWithText(str(R.string.ai_session_delete)).performClick()

        compose.onNodeWithText(str(R.string.ai_session_delete_title)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ai_session_delete_body)).assertIsDisplayed()
    }

    @Test
    fun confirmingDeleteTargetsTheCurrentSessionAndToastsSuccess() {
        MaodouAgentService.currentSessionId.value = "s-topbar-test"
        mockkObject(MaodouAgentSessionDeletion)
        try {
            every { MaodouAgentSessionDeletion.deleteSession(any(), any()) } returns true

            compose.setContent { AgentTopBar(running = false, onBack = {}) }
            compose.onNodeWithContentDescription(str(R.string.agent_more_actions)).performClick()
            compose.onNodeWithText(str(R.string.ai_session_delete)).performClick()
            compose.onNodeWithText(str(R.string.ai_session_delete_confirm)).performClick()

            compose.runOnIdle {
                verify(exactly = 1) {
                    MaodouAgentSessionDeletion.deleteSession(any(), "s-topbar-test")
                }
                assertEquals(str(R.string.ai_session_deleted), ShadowToast.getTextOfLatestToast())
            }
        } finally {
            unmockkObject(MaodouAgentSessionDeletion)
            MaodouAgentService.currentSessionId.value = null
        }
        assertNull(MaodouAgentService.currentSessionId.value)
    }
}
