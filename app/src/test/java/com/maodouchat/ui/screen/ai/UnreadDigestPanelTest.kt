package com.maodouchat.ui.screen.ai

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.R
import com.maodouchat.ai.agent.MaodouAiInbox
import com.maodouchat.ai.agent.MaodouInboxExtract
import com.maodouchat.ai.agent.MaodouUnreadDigest
import com.maodouchat.domain.messaging.AgentErrorPresentationPolicy
import com.maodouchat.domain.messaging.UnreadDigestChat
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * AI 收件箱外壳与未读摘要页签：加载 / 空 / 失败 / 成功、跳会话、折叠、取消，
 * 以及两个页签的切换。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class UnreadDigestPanelTest {

    @get:Rule
    val compose = createComposeRule()

    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun str(id: Int, vararg args: Any): String = context.getString(id, *args)

    private fun panel(
        digest: MaodouUnreadDigest.State = MaodouUnreadDigest.State.Idle,
        extract: MaodouInboxExtract.State = MaodouInboxExtract.State.Idle,
        tab: MaodouAiInbox.Tab = MaodouAiInbox.Tab.DIGEST,
        handled: Set<String> = emptySet(),
        onSelectTab: (MaodouAiInbox.Tab) -> Unit = {},
        onClose: () -> Unit = {},
        onRetryDigest: () -> Unit = {},
        onRetryExtract: () -> Unit = {},
        onToggleItem: (String) -> Unit = {},
        onOpenChat: (String) -> Unit = {},
    ) {
        compose.setContent {
            AiInboxPanel(
                ui = MaodouAiInbox.UiState(open = true, tab = tab),
                digest = digest,
                extract = extract,
                handled = handled,
                onSelectTab = onSelectTab,
                onClose = onClose,
                onRetryDigest = onRetryDigest,
                onRetryExtract = onRetryExtract,
                onToggleItem = onToggleItem,
                onOpenChat = onOpenChat,
            )
        }
    }

    @Test
    fun loadingStateShowsProgressCopyAndCanCancel() {
        var closed = 0
        panel(digest = MaodouUnreadDigest.State.Loading, onClose = { closed++ })

        compose.onNodeWithText(str(R.string.ai_inbox_title)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ai_unread_digest_loading)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ai_inbox_cancel)).performClick()
        compose.runOnIdle { assertEquals(1, closed) }
    }

    @Test
    fun emptyStateExplainsThereIsNothingToSummarize() {
        panel(digest = MaodouUnreadDigest.State.Empty)

        compose.onNodeWithText(str(R.string.ai_unread_digest_empty_title)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ai_unread_digest_empty_body)).assertIsDisplayed()
    }

    @Test
    fun mediaOnlyUnreadIsNotWordedAsCaughtUp() {
        panel(digest = MaodouUnreadDigest.State.NoText(totalUnread = 7))

        compose.onNodeWithText(str(R.string.ai_unread_digest_no_text_title)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ai_unread_digest_no_text_body, 7)).assertIsDisplayed()
    }

    @Test
    fun scopeFailureUsesTheReadScopeCopyNotTheRawError() {
        panel(
            digest = MaodouUnreadDigest.State.Failed(
                AgentErrorPresentationPolicy.Kind.UNKNOWN,
                scopeUnavailable = true,
            )
        )

        compose.onNodeWithText(str(R.string.ai_unread_digest_scope_error)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ai_unread_digest_failed)).assertIsDisplayed()
    }

    @Test
    fun modelFailureMapsToLocalizedCopyAndRetries() {
        var retries = 0
        panel(
            digest = MaodouUnreadDigest.State.Failed(AgentErrorPresentationPolicy.Kind.AUTH),
            onRetryDigest = { retries++ },
        )

        compose.onNodeWithText(str(R.string.agent_error_auth)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ai_unread_digest_retry)).performClick()
        compose.runOnIdle { assertEquals(1, retries) }
    }

    @Test
    fun readyStateShowsSummaryTruncationAndJumpsToChat() {
        var opened: String? = null
        var closed = 0
        panel(
            digest = MaodouUnreadDigest.State.Ready(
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
            onOpenChat = { opened = it },
        )

        compose.onNodeWithText(str(R.string.ai_unread_digest_subtitle, 2, 20)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ai_unread_digest_truncated, 15, 20)).assertIsDisplayed()
        compose.onNodeWithText(
            str(R.string.ai_unread_digest_chat_row, "产品群", 12)
        ).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("c-1", opened) }

        compose.onNodeWithContentDescription(str(R.string.ai_unread_digest_close)).performClick()
        compose.runOnIdle { assertEquals(1, closed) }
    }

    @Test
    fun longSummaryStartsCollapsedAndCanExpand() {
        panel(
            digest = MaodouUnreadDigest.State.Ready(
                summary = "长摘要。".repeat(80),
                chats = listOf(UnreadDigestChat("c-1", "产品群", 3, 3)),
                totalUnread = 3,
                includedMessages = 3,
                truncated = false,
            )
        )

        compose.onNodeWithText(str(R.string.ai_inbox_expand)).assertIsDisplayed().performClick()
        compose.onNodeWithText(str(R.string.ai_inbox_collapse)).assertIsDisplayed()
    }

    @Test
    fun switchingToExtractTabLoadsTheSecondSection() {
        var selected: MaodouAiInbox.Tab? = null
        panel(
            extract = MaodouInboxExtract.State.Empty,
            onSelectTab = { selected = it },
        )

        compose.onNodeWithText(str(R.string.ai_inbox_tab_extract)).performClick()
        compose.runOnIdle { assertEquals(MaodouAiInbox.Tab.EXTRACT, selected) }
    }
}
