package com.maodouchat.ui.screen.ai

import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.R
import com.maodouchat.ui.theme.MaodouDesign
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * AI 输入栏的交互覆盖：发送 / 停止 / 空内容 / 4000 字上限 / 等待审批时禁用。
 * 此前只有 Screen 级手工验证，按钮的 enabled 状态与回调参数没有自动化断言。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MaodouAgentInputBarTest {

    @get:Rule
    val compose = createComposeRule()

    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun str(id: Int): String = context.getString(id)

    @Test
    fun typingEnablesSendAndSendDeliversTheDraftThenClearsIt() {
        var sent: String? = null
        var stops = 0
        compose.setContent {
            AgentInputBar(
                running = false,
                hasPending = false,
                onSend = { sent = it },
                onStop = { stops++ },
            )
        }

        val send = compose.onNodeWithContentDescription(str(R.string.agent_send))
        send.assertIsDisplayed().assertIsNotEnabled()

        compose.onNode(hasSetTextAction()).performTextInput("你好，帮我看看今天的待办")
        send.assertIsEnabled()
        send.performClick()

        compose.runOnIdle {
            assertEquals("你好，帮我看看今天的待办", sent)
            assertEquals(0, stops)
        }
        // 发送后草稿清空，按钮回到禁用态。
        send.assertIsNotEnabled()
    }

    @Test
    fun whitespaceOnlyDraftNeverSends() {
        var sent: String? = null
        compose.setContent {
            AgentInputBar(running = false, hasPending = false, onSend = { sent = it }, onStop = {})
        }

        compose.onNode(hasSetTextAction()).performTextInput("    ")
        val send = compose.onNodeWithContentDescription(str(R.string.agent_send))
        send.assertIsNotEnabled()
        // 触摸注入绕过语义 enabled，验证 clickable(enabled=false) 真的丢弃点击。
        send.performTouchInput { click() }

        compose.runOnIdle { assertEquals(null, sent) }
    }

    @Test
    fun draftIsCappedAtFourThousandCharacters() {
        var sent: String? = null
        compose.setContent {
            AgentInputBar(running = false, hasPending = false, onSend = { sent = it }, onStop = {})
        }

        compose.onNode(hasSetTextAction()).performTextInput("a".repeat(4_500))
        compose.onNodeWithContentDescription(str(R.string.agent_send)).performClick()

        compose.runOnIdle {
            val value = requireNotNull(sent) { "发送回调应收到截断后的内容" }
            assertEquals(4_000, value.length)
            assertTrue(value.all { it == 'a' })
        }
    }

    @Test
    fun runningSwapsSendForStopAndStopFires() {
        var sent: String? = null
        var stops = 0
        compose.setContent {
            AgentInputBar(running = true, hasPending = false, onSend = { sent = it }, onStop = { stops++ })
        }

        compose.onNodeWithContentDescription(str(R.string.agent_send)).assertDoesNotExist()
        val stop = compose.onNodeWithContentDescription(str(R.string.agent_stop))
        stop.assertIsDisplayed().assertIsEnabled().performClick()

        compose.runOnIdle {
            assertEquals(1, stops)
            assertEquals(null, sent)
        }
    }

    @Test
    fun pendingApprovalDisablesBothDraftAndSend() {
        var sent: String? = null
        compose.setContent {
            AgentInputBar(running = false, hasPending = true, onSend = { sent = it }, onStop = {})
        }

        // enabled=false 的 OutlinedTextField 不再暴露 SetText 语义，连输入动作都不存在。
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        val send = compose.onNodeWithContentDescription(str(R.string.agent_send))
        send.assertIsNotEnabled()
        send.performTouchInput { click() }
        compose.runOnIdle { assertEquals(null, sent) }
    }

    @Test
    fun sendButtonKeepsTheMinimumTouchTarget() {
        compose.setContent {
            AgentInputBar(running = false, hasPending = false, onSend = {}, onStop = {})
        }

        compose.onNodeWithContentDescription(str(R.string.agent_send))
            .assertWidthIsEqualTo(MaodouDesign.Size.minTouchTarget)
            .assertHeightIsEqualTo(MaodouDesign.Size.minTouchTarget)
    }
}
