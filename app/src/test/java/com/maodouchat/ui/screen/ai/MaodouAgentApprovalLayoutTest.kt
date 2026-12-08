package com.maodouchat.ui.screen.ai

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.R
import com.maodouchat.ai.agent.MaodouAiInbox
import com.maodouchat.ai.agent.MaodouInboxExtract
import com.maodouchat.ai.agent.MaodouUnreadDigest
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentToolCall
import com.maodouchat.domain.messaging.PendingAgentApproval
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 审批卡被底部挤压的三条边界：
 * 1) 输入栏存在时卡片完整可见（长参数不再把卡片撑出屏幕）；
 * 2) 键盘（IME）弹起时卡片不被压成 0 高；
 * 3) 卡片出现时列表滚到底，最后一条消息仍可见。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class MaodouAgentApprovalLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun str(id: Int): String = context.getString(id)

    private fun pending(argsJson: String = "{}") = PendingAgentApproval(
        call = AgentToolCall(id = "call-1", name = "send_text_message", argumentsJson = argsJson),
        preview = "发送一条消息",
    )

    private fun longArgs(): String =
        buildString {
            append("{\"chatId\":\"c-1\",\"text\":\"")
            repeat(300) { append("很长的参数") }
            append("\"}")
        }

    /**
     * 复刻生产布局：正文 weight(1f) + 底部审批栈（无 Scrim）。
     * 输入栏与卡片都在时，卡片底部必须落在输入栏顶部之上，卡片高度不得为 0。
     */
    @Test
    fun longArgumentsKeepCardVisibleAboveInputBar() {
        compose.setContent {
            MaterialTheme {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth().testTag("body"))
                    AgentApprovalBottomStack(
                        pending = pending(longArgs()),
                        running = false,
                        error = null,
                        onApprove = {},
                        onReject = {},
                        onSend = {},
                        onStop = {},
                    )
                }
            }
        }

        val stack = compose.onNodeWithTag(BOTTOM_STACK_TAG).getUnclippedBoundsInRoot()
        val body = compose.onNodeWithTag("body").getUnclippedBoundsInRoot()
        assertEquals("正文必须止于底部栈顶", stack.top.value, body.bottom.value, 0.5f)
        assertTrue("长参数下底部栈不得超出屏幕", stack.bottom.value <= 891f)
        compose.onNodeWithText(str(R.string.agent_approve)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.agent_reject)).assertIsDisplayed()
    }

    /** 键盘 336dp 弹起：底部栈整体上移，审批卡仍完整可见且不与 IME 重叠。 */
    @Test
    fun imeKeepsApprovalCardFullyVisible() {
        var imeDp by mutableStateOf(0)
        compose.setContent {
            MaterialTheme {
                Column(
                    Modifier.fillMaxSize(),
                ) {
                    Box(Modifier.weight(1f).fillMaxWidth().testTag("body"))
                    AgentApprovalBottomStack(
                        pending = pending(),
                        running = false,
                        error = null,
                        onApprove = {},
                        onReject = {},
                        onSend = {},
                        onStop = {},
                        imeInsets = WindowInsets(bottom = imeDp.dp),
                        navigationBarInsets = WindowInsets(0, 0, 0, 0),
                    )
                }
            }
        }

        val cardHeight = compose.onNodeWithText(str(R.string.agent_approve))
            .getUnclippedBoundsInRoot().let { it.bottom.value - it.top.value }
        val stackBefore = compose.onNodeWithTag(BOTTOM_STACK_TAG).getUnclippedBoundsInRoot()

        compose.runOnIdle { imeDp = 336 }
        compose.waitForIdle()

        val stack = compose.onNodeWithTag(BOTTOM_CONTENT_TAG).getUnclippedBoundsInRoot()
        assertEquals("底部内容必须贴 IME 上沿", 891f - 336f, stack.bottom.value, 1f)
        assertTrue(
            "输入栏必须保留原高度",
            stack.bottom.value - stack.top.value >= stackBefore.bottom.value - stackBefore.top.value,
        )
        assertTrue("审批按钮必须仍可点击", cardHeight >= 32f)
        compose.onNodeWithText(str(R.string.agent_approve)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.agent_reject)).assertIsDisplayed()
    }

    /** 审批卡出现时列表自动滚到底：最后一条消息与卡片同时可见。 */
    @Test
    fun approvalInsertionScrollsLastMessageIntoView() {
        var pendingState by mutableStateOf<PendingAgentApproval?>(null)
        lateinit var listState: LazyListState
        var totalItems by mutableStateOf(30)

        compose.setContent {
            MaterialTheme {
                Column(Modifier.fillMaxSize()) {
                    val state = rememberLazyListState()
                    listState = state
                    AgentContentPane(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        inbox = MaodouAiInbox.UiState(),
                        digest = MaodouUnreadDigest.State.Idle,
                        extract = MaodouInboxExtract.State.Idle,
                        handledKeys = emptySet(),
                        messages = List(totalItems) { idx ->
                            AgentChatMessage(
                                role = if (idx % 2 == 0) "user" else "assistant",
                                content = "第 ${idx + 1} 条消息",
                            )
                        },
                        hasStreaming = false,
                        streamingText = remember { mutableStateOf("") },
                        running = false,
                        listState = state,
                        onPrompt = {},
                        onOpenChat = {},
                        onOpenAiTasks = {},
                    )
                    AgentScrollToLatestEffect(
                        listState = state,
                        messageCount = totalItems,
                        hasStreaming = false,
                        pendingApproval = pendingState != null,
                    )
                    AgentApprovalBottomStack(
                        pending = pendingState,
                        running = false,
                        error = null,
                        onApprove = {},
                        onReject = {},
                        onSend = {},
                        onStop = {},
                    )
                }
            }
        }

        compose.waitForIdle()
        assertTrue("初始未在底部", listState.firstVisibleItemIndex < 29)
        compose.runOnIdle {
            totalItems = 31
            pendingState = pending()
        }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(30, listState.layoutInfo.visibleItemsInfo.last().index) }
        compose.onNodeWithText("第 31 条消息").assertIsDisplayed()
        compose.onNodeWithText(str(R.string.agent_approve)).assertIsDisplayed()
    }

    /** 过期提示：只渲染一次，点「知道了」后消失，输入栏与审批操作不受影响。 */
    @Test
    fun expiredApprovalNoticeIsVisibleOnceAndDismisses() {
        var notice by mutableStateOf(true)
        var dismissals = 0
        compose.setContent {
            MaterialTheme {
                AgentApprovalBottomStack(
                    pending = null,
                    expiredNotice = notice,
                    running = false,
                    error = null,
                    onApprove = {},
                    onReject = {},
                    onDismissExpiredNotice = {
                        dismissals++
                        notice = false
                    },
                    onSend = {},
                    onStop = {},
                )
            }
        }

        compose.onNodeWithText(str(R.string.ai_approval_expired_notice)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ai_approval_expired_dismiss)).performClick()
        compose.waitForIdle()

        compose.runOnIdle { assertEquals(1, dismissals) }
        compose.onNodeWithText(str(R.string.ai_approval_expired_notice)).assertDoesNotExist()
        compose.onNodeWithText(str(R.string.agent_input_hint)).assertIsDisplayed()
    }
}
