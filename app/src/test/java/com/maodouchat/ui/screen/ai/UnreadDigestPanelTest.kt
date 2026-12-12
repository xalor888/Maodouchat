package com.maodouchat.ui.screen.ai

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.R
import com.maodouchat.ai.agent.MaodouUnreadDigest
import com.maodouchat.domain.messaging.AgentErrorPresentationPolicy
import com.maodouchat.domain.messaging.UnreadDigestChat
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 未读摘要四态：加载 / 空 / 失败 / 成功，以及成功态的「跳会话」与关闭。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class UnreadDigestPanelTest {

    @get:Rule
    val compose = createComposeRule()

    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun str(id: Int, vararg args: Any): String = context.getString(id, *args)

    @Test
    fun loadingStateShowsProgressCopy() {
        compose.setContent {
            UnreadDigestPanel(MaodouUnreadDigest.State.Loading, {}, {}, {})
        }

        compose.onNodeWithText(str(R.string.ai_unread_digest_title)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ai_unread_digest_loading)).assertIsDisplayed()
    }

    @Test
    fun emptyStateExplainsThereIsNothingToSummarize() {
        compose.setContent {
            UnreadDigestPanel(MaodouUnreadDigest.State.Empty, {}, {}, {})
        }

        compose.onNodeWithText(str(R.string.ai_unread_digest_empty_title)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ai_unread_digest_empty_body)).assertIsDisplayed()
    }

    @Test
    fun mediaOnlyUnreadIsNotWordedAsCaughtUp() {
        compose.setContent {
            UnreadDigestPanel(MaodouUnreadDigest.State.NoText(totalUnread = 7), {}, {}, {})
        }

        compose.onNodeWithText(str(R.string.ai_unread_digest_no_text_title)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ai_unread_digest_no_text_body, 7)).assertIsDisplayed()
    }

    @Test
    fun scopeFailureUsesTheReadScopeCopyNotTheRawError() {
        compose.setContent {
            UnreadDigestPanel(
                MaodouUnreadDigest.State.Failed(
                    AgentErrorPresentationPolicy.Kind.UNKNOWN,
                    scopeUnavailable = true,
                ),
                {}, {}, {}
            )
        }

        compose.onNodeWithText(str(R.string.ai_unread_digest_scope_error)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ai_unread_digest_failed)).assertIsDisplayed()
    }

    @Test
    fun modelFailureMapsToLocalizedCopyAndRetries() {
        var retries = 0
        compose.setContent {
            UnreadDigestPanel(
                MaodouUnreadDigest.State.Failed(AgentErrorPresentationPolicy.Kind.AUTH),
                onClose = {},
                onRetry = { retries++ },
                onOpenChat = {},
            )
        }

        compose.onNodeWithText(str(R.string.agent_error_auth)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ai_unread_digest_retry)).performClick()
        compose.runOnIdle { assertEquals(1, retries) }
    }

    @Test
    fun readyStateShowsSummaryTruncationAndJumpsToChat() {
        var opened: String? = null
        var closed = 0
        compose.setContent {
            UnreadDigestPanel(
                MaodouUnreadDigest.State.Ready(
                    summary = "产品群在等你确认预算；18:00 前要给结论。",
                    chats = listOf(
                        UnreadDigestChat("c-1", "产品群", unreadCount = 12, includedMessages = 12),
                        UnreadDigestChat("c-2", "Alice", unreadCount = 3, includedMessages = 3),
                    ),
                    totalUnread = 20,
                    includedMessages = 15,
                    truncated = true,
                ),
                onClose = { closed++ },
                onRetry = {},
                onOpenChat = { opened = it },
            )
        }

        compose.onNodeWithText(str(R.string.ai_unread_digest_subtitle, 2, 20)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ai_unread_digest_truncated, 15, 20)).assertIsDisplayed()
        compose.onNodeWithText(
            str(R.string.ai_unread_digest_chat_row, "产品群", 12)
        ).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("c-1", opened) }

        compose.onNodeWithContentDescription(str(R.string.ai_unread_digest_close)).performClick()
        compose.runOnIdle { assertEquals(1, closed) }
    }
}
