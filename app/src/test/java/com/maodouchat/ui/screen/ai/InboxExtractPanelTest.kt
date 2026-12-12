package com.maodouchat.ui.screen.ai

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.R
import com.maodouchat.ai.agent.MaodouAiInbox
import com.maodouchat.ai.agent.MaodouInboxExtract
import com.maodouchat.ai.agent.MaodouUnreadDigest
import com.maodouchat.domain.messaging.AgentErrorPresentationPolicy
import com.maodouchat.domain.messaging.AgentResolvedTime
import com.maodouchat.domain.messaging.InboxExtractItem
import com.maodouchat.domain.messaging.InboxExtractKind
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 提取清单页签：四态、分组、勾选、可解析时间点与解析不出时的原文。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h1200dp")
class InboxExtractPanelTest {

    @get:Rule
    val compose = createComposeRule()

    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun str(id: Int, vararg args: Any): String = context.getString(id, *args)

    private fun item(
        key: String,
        kind: InboxExtractKind,
        text: String,
        dueRaw: String? = null,
        due: AgentResolvedTime? = null,
    ) = InboxExtractItem(
        key = key,
        kind = kind,
        chatId = "c-$key",
        chatTitle = "产品群",
        sender = "Alice",
        text = text,
        dueRaw = dueRaw,
        due = due,
    )

    private fun panel(
        extract: MaodouInboxExtract.State,
        handled: Set<String> = emptySet(),
        built: Set<String> = emptySet(),
        building: Set<String> = emptySet(),
        buildErrors: Map<String, MaodouInboxExtract.BuildFailure> = emptyMap(),
        onClose: () -> Unit = {},
        onRetry: () -> Unit = {},
        onToggle: (String) -> Unit = {},
        onOpenChat: (String) -> Unit = {},
        onOpenAiTasks: (String) -> Unit = {},
        onBuildTask: (InboxExtractItem) -> Unit = {},
    ) {
        compose.setContent {
            AiInboxPanel(
                ui = MaodouAiInbox.UiState(open = true, tab = MaodouAiInbox.Tab.EXTRACT),
                digest = MaodouUnreadDigest.State.Idle,
                extract = extract,
                handled = handled,
                built = built,
                building = building,
                buildErrors = buildErrors,
                onSelectTab = {},
                onClose = onClose,
                onRetryDigest = {},
                onRetryExtract = onRetry,
                onToggleItem = onToggle,
                onOpenChat = onOpenChat,
                onOpenAiTasks = onOpenAiTasks,
                onBuildTask = onBuildTask,
            )
        }
    }

    @Test
    fun loadingStateCanCancel() {
        var closed = 0
        panel(MaodouInboxExtract.State.Loading, onClose = { closed++ })

        compose.onNodeWithText(str(R.string.ai_inbox_extract_loading)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ai_inbox_cancel)).performClick()
        compose.runOnIdle { assertEquals(1, closed) }
    }

    @Test
    fun emptyStateHasItsOwnCopy() {
        panel(MaodouInboxExtract.State.Empty)
        compose.onNodeWithText(str(R.string.ai_inbox_extract_empty_title)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ai_inbox_extract_empty_body)).assertIsDisplayed()
    }

    @Test
    fun mediaOnlyStateHasItsOwnCopy() {
        panel(MaodouInboxExtract.State.NoText(totalUnread = 4))
        compose.onNodeWithText(str(R.string.ai_inbox_extract_no_text_title)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ai_inbox_extract_no_text_body, 4)).assertIsDisplayed()
    }

    @Test
    fun failureMapsToLocalizedCopyAndRetries() {
        var retries = 0
        panel(
            MaodouInboxExtract.State.Failed(AgentErrorPresentationPolicy.Kind.TIMEOUT),
            onRetry = { retries++ },
        )

        compose.onNodeWithText(str(R.string.ai_inbox_extract_failed)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.agent_error_timeout)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ai_inbox_extract_retry)).performClick()
        compose.runOnIdle { assertEquals(1, retries) }
    }

    @Test
    fun readyStateGroupsItemsAndShowsResolvedAndRawTimes() {
        val resolved = AgentResolvedTime(
            dateTime = LocalDateTime.of(2026, 12, 9, 15, 0),
            hasTime = true,
            deadlineOnly = false,
        )
        val items = listOf(
            item("m1", InboxExtractKind.MENTION, "记得看下这份周报"),
            item("q1", InboxExtractKind.QUESTION, "预算表你确认了吗"),
            item("c1", InboxExtractKind.COMMITMENT, "明天下午3点前发我", "明天下午3点", resolved),
            item("c2", InboxExtractKind.COMMITMENT, "明天3点碰一下", "明天3点"),
        )
        panel(
            MaodouInboxExtract.State.Ready(
                items = items,
                totalUnread = 9,
                includedMessages = 4,
                truncated = false,
            )
        )

        compose.onNodeWithText(str(R.string.ai_inbox_extract_subtitle, 4, 9)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.ai_inbox_extract_handled, 0, 4)).assertIsDisplayed()
        compose.onNodeWithText(
            str(R.string.ai_inbox_extract_group, str(R.string.ai_inbox_extract_kind_mention), 1)
        ).assertIsDisplayed()
        compose.onNodeWithText(
            str(R.string.ai_inbox_extract_group, str(R.string.ai_inbox_extract_kind_question), 1)
        ).assertIsDisplayed()
        compose.onNodeWithText(
            str(R.string.ai_inbox_extract_group, str(R.string.ai_inbox_extract_kind_commitment), 2)
        ).assertIsDisplayed()
        compose.onNodeWithText("12-09 15:00").assertIsDisplayed()
        compose.onNodeWithText("明天3点").assertIsDisplayed()
    }

    @Test
    fun tappingAnItemMarksItHandled() {
        var toggled: String? = null
        val items = listOf(item("q1", InboxExtractKind.QUESTION, "预算表你确认了吗"))
        panel(
            MaodouInboxExtract.State.Ready(
                items = items,
                totalUnread = 3,
                includedMessages = 1,
                truncated = false,
            ),
            onToggle = { toggled = it },
        )

        compose.onNodeWithText("预算表你确认了吗").performClick()
        compose.runOnIdle { assertEquals("q1", toggled) }
    }

    @Test
    fun handledItemShowsOverallProgress() {
        val items = listOf(
            item("q1", InboxExtractKind.QUESTION, "预算表你确认了吗"),
            item("q2", InboxExtractKind.QUESTION, "周五能上线吗"),
        )
        panel(
            MaodouInboxExtract.State.Ready(
                items = items,
                totalUnread = 5,
                includedMessages = 2,
                truncated = false,
            ),
            handled = setOf("q1"),
        )

        compose.onNodeWithText(str(R.string.ai_inbox_extract_handled, 1, 2)).assertIsDisplayed()
    }

    @Test
    fun openChatActionCarriesTheChatId() {
        var opened: String? = null
        val items = listOf(item("q1", InboxExtractKind.QUESTION, "预算表你确认了吗"))
        panel(
            MaodouInboxExtract.State.Ready(
                items = items,
                totalUnread = 3,
                includedMessages = 1,
                truncated = false,
            ),
            onOpenChat = { opened = it },
        )

        compose.onAllNodesWithContentDescription(str(R.string.ai_unread_digest_open_chat))[0]
            .performClick()
        compose.runOnIdle { assertEquals("c-q1", opened) }
    }

    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-w411dp-h891dp")
    fun commitmentItemOffersCreateTaskAction() {
        val resolved = AgentResolvedTime(
            dateTime = LocalDateTime.of(2026, 12, 9, 15, 0),
            hasTime = true,
            deadlineOnly = false,
        )
        val items = listOf(
            item("c1", InboxExtractKind.COMMITMENT, "明天下午3点前发我", "明天下午3点", resolved),
        )
        panel(
            MaodouInboxExtract.State.Ready(
                items = items,
                totalUnread = 3,
                includedMessages = 1,
                truncated = false,
            )
        )

        compose.onNodeWithText("Create task").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-w411dp-h1200dp")
    fun tappingCreateTaskCarriesTheItem() {
        var builtItem: InboxExtractItem? = null
        val items = listOf(
            item("c1", InboxExtractKind.COMMITMENT, "明天下午3点前发我", "明天下午3点"),
        )
        panel(
            MaodouInboxExtract.State.Ready(
                items = items,
                totalUnread = 1,
                includedMessages = 1,
                truncated = false,
            ),
            onBuildTask = { builtItem = it },
        )

        compose.onNodeWithText("Create task").performClick()
        compose.runOnIdle { assertEquals("c1", builtItem?.key) }
    }

    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-w411dp-h1200dp")
    fun builtItemShowsCreatedCopyAndHidesTheAction() {
        val items = listOf(
            item("c1", InboxExtractKind.COMMITMENT, "明天下午3点前发我", "明天下午3点"),
        )
        panel(
            MaodouInboxExtract.State.Ready(
                items = items,
                totalUnread = 1,
                includedMessages = 1,
                truncated = false,
            ),
            built = setOf("c1"),
        )

        compose.onNodeWithText("Task created").assertIsDisplayed()
        compose.onNodeWithText("Create task").assertDoesNotExist()
    }

    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-w411dp-h1200dp")
    fun builtItemOffersAViewTasksEntry() {
        var opened: String? = null
        val items = listOf(
            item("c1", InboxExtractKind.COMMITMENT, "明天下午3点前发我", "明天下午3点"),
        )
        panel(
            MaodouInboxExtract.State.Ready(
                items = items,
                totalUnread = 1,
                includedMessages = 1,
                truncated = false,
            ),
            built = setOf("c1"),
            onOpenAiTasks = { opened = it },
        )

        compose.onNodeWithText("View tasks").assertIsDisplayed()
        compose.onNodeWithText("View tasks").performClick()
        compose.runOnIdle { assertEquals("c-c1", opened) }
    }

    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-w411dp-h1200dp")
    fun gateDeniedBuildExplainsItselfAndKeepsTheAction() {
        val items = listOf(
            item("c1", InboxExtractKind.COMMITMENT, "明天下午3点前发我", "明天下午3点"),
        )
        panel(
            MaodouInboxExtract.State.Ready(
                items = items,
                totalUnread = 1,
                includedMessages = 1,
                truncated = false,
            ),
            buildErrors = mapOf("c1" to MaodouInboxExtract.BuildFailure.GATE_DENIED),
        )

        compose
            .onNodeWithText("This chat is secret or locked, so no task was created.")
            .assertIsDisplayed()
        compose.onNodeWithText("Create task").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-w411dp-h1200dp")
    fun writeFailureHasItsOwnCopy() {
        val items = listOf(
            item("c1", InboxExtractKind.COMMITMENT, "明天下午3点前发我", "明天下午3点"),
        )
        panel(
            MaodouInboxExtract.State.Ready(
                items = items,
                totalUnread = 1,
                includedMessages = 1,
                truncated = false,
            ),
            buildErrors = mapOf("c1" to MaodouInboxExtract.BuildFailure.WRITE_FAILED),
        )

        compose.onNodeWithText("Could not save the task. Try again.").assertIsDisplayed()
        compose.onNodeWithText("Create task").assertIsDisplayed()
    }
}
