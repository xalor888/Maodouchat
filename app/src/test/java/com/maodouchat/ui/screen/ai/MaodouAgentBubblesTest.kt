package com.maodouchat.ui.screen.ai

import android.content.ClipboardManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.R
import com.maodouchat.domain.messaging.AgentChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/**
 * AI 气泡渲染分支：用户/助手、复制入口、工具状态卡（本地化名 + 80 字截断）、
 * 思考指示、流式光标。此前这些分支没有直接渲染断言。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MaodouAgentBubblesTest {

    @get:Rule
    val compose = createComposeRule()

    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun str(id: Int): String = context.getString(id)

    private fun str(id: Int, vararg args: Any): String = context.getString(id, *args)

    @Test
    fun userMessageRendersTextWithoutCopyAction() {
        compose.setContent {
            AgentMessageRow(AgentChatMessage(role = "user", content = "帮我把这条消息撤回"))
        }

        compose.onNodeWithText("帮我把这条消息撤回").assertIsDisplayed()
        compose.onNodeWithContentDescription(str(R.string.common_copy)).assertDoesNotExist()
    }

    @Test
    fun assistantMessageCopiesItsContentAndShowsToast() {
        compose.setContent {
            AgentMessageRow(AgentChatMessage(role = "assistant", content = "已经帮你撤回了两条消息。"))
        }

        compose.onNodeWithText("已经帮你撤回了两条消息。").assertIsDisplayed()
        // Robolectric：performClick 在测试线程直接分发语义动作时，回调里的
        // Toast/剪贴板写入会静默丢失；这里在 UI 线程触发同一个 OnClick 语义动作。
        compose.runOnIdle {
            val copyNode = compose.onNodeWithContentDescription(str(R.string.common_copy))
                .fetchSemanticsNode()
            copyNode.config[SemanticsActions.OnClick].action?.invoke()
            val clipboard = context.getSystemService(ClipboardManager::class.java)
            assertEquals(
                "已经帮你撤回了两条消息。",
                clipboard.primaryClip?.getItemAt(0)?.text?.toString(),
            )
            assertEquals(str(R.string.ai_copied), ShadowToast.getTextOfLatestToast())
        }
    }

    @Test
    fun blankAssistantMessageHidesCopyAction() {
        compose.setContent {
            AgentMessageRow(AgentChatMessage(role = "assistant", content = "   "))
        }

        compose.onNodeWithContentDescription(str(R.string.common_copy)).assertDoesNotExist()
    }

    @Test
    fun toolStatusCardLocalizesKnownToolAndTruncatesLongContent() {
        val content = "x".repeat(120)
        compose.setContent {
            AgentToolStatusCard(
                AgentChatMessage(
                    role = "tool",
                    content = content,
                    toolName = "send_text_message",
                )
            )
        }

        val label = str(AgentToolLabelRes.of("send_text_message"))
        compose.onNodeWithText(str(R.string.ai_tool_running, label, content.take(80)))
            .assertIsDisplayed()
    }

    @Test
    fun unknownToolFallsBackToItsRawName() {
        compose.setContent {
            AgentToolStatusCard(
                AgentChatMessage(role = "tool", content = "done", toolName = "mystery_tool")
            )
        }

        compose.onNodeWithText(str(R.string.ai_tool_running, "mystery_tool", "done"))
            .assertIsDisplayed()
    }

    @Test
    fun missingToolNameFallsBackToInternalLabel() {
        compose.setContent {
            AgentToolStatusCard(AgentChatMessage(role = "tool", content = "done", toolName = null))
        }

        compose.onNodeWithText(str(R.string.ai_tool_running, str(R.string.ai_tool_internal), "done"))
            .assertIsDisplayed()
    }

    @Test
    fun thinkingIndicatorRenders() {
        compose.setContent { AgentThinkingIndicator() }

        compose.onNodeWithText(str(R.string.ai_thinking_bubble)).assertIsDisplayed()
    }

    @Test
    fun streamingBubbleRendersPartialTextWithCursor() {
        compose.setContent { AgentStreamingBubble("我正在整理你的待办") }

        compose.onNodeWithText("我正在整理你的待办▍").assertIsDisplayed()
    }

    /**
     * 消息正文按纯文本渲染——Markdown 标记原样显示，不会被解释成样式。
     * 这是一条行为钉死：引入 Markdown 渲染时这里会红，提醒同步改测试与无障碍语义。
     */
    @Test
    fun markdownIsRenderedVerbatim() {
        val markdown = "**粗体** 和 `code`"
        compose.setContent {
            AgentMessageRow(AgentChatMessage(role = "assistant", content = markdown))
        }

        compose.onNodeWithText(markdown).assertIsDisplayed()
    }

    @Test
    fun veryLongMessageStillRenders() {
        val long = "长".repeat(20_000)
        compose.setContent {
            AgentMessageRow(AgentChatMessage(role = "assistant", content = long))
        }

        val nodes = compose.onAllNodes(androidx.compose.ui.test.hasText(long)).fetchSemanticsNodes()
        assertTrue("超长消息应有一个文本节点被渲染", nodes.isNotEmpty())
    }
}
