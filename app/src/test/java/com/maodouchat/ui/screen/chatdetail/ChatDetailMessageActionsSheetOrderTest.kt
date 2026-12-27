package com.maodouchat.ui.screen.chatdetail

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import io.mockk.mockk
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h1600dp")
class ChatDetailMessageActionsSheetOrderTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    private fun renderSheet(
        message: Message,
        state: ChatDetailUiState,
        chatAiSurfacesVisible: Boolean = true,
    ) {
        compose.setContent {
            MaterialTheme {
                ChatDetailMessageActionsSheet(
                    onMessageToActionsDismiss = {},
                    chatCopiedMsg = "copied",
                    chatTranslationCopiedMsg = "translation copied",
                    chatTranscriptCopiedMsg = "transcript copied",
                    chatClipboardMessageLabel = "message",
                    chatClipboardTranslationLabel = "translation",
                    chatClipboardTranscriptLabel = "transcript",
                    chatAiSurfacesVisible = chatAiSurfacesVisible,
                    message = message,
                    state = state,
                    viewModel = mockk(relaxed = true),
                    context = context,
                    senderName = "Alice",
                    onMessageToActions = {},
                    onMessageToDelete = {},
                    onMessageToRevoke = {},
                    onMessagesToForward = {},
                    onMessageToEdit = {},
                    onMessageToRemind = {},
                    onMessageToTranslate = {},
                    onMessageToReport = {},
                    onMessageForReadReceipts = {},
                    onMessageToAnalyzeImage = {},
                    onMessageToAnalyzeFile = {},
                    onMessageToInfo = {},
                    onEditDraft = {},
                    onReplyTarget = {},
                    onSelectedMessageIds = {},
                )
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `sheet orders core actions before copy and hides empty ai header`() {
        val message = Message(
            id = "m-order",
            chatId = "c1",
            senderId = "u1",
            content = "hello world",
            type = MessageType.TEXT,
            timestamp = System.currentTimeMillis(),
            status = MessageStatus.SENT,
        )
        val state = ChatDetailUiState(
            currentUserId = "u1",
            chatIsGroup = false,
            aiEnabled = true,
            replyCounts = mapOf("m-order" to 2),
        )
        renderSheet(message = message, state = state)

        fun topOf(resId: Int): Float =
            compose.onNodeWithText(context.getString(resId)).getUnclippedBoundsInRoot().top.value

        val orderedTops = listOf(
            topOf(R.string.message_reply),
            topOf(R.string.chat_view_replies),
            topOf(R.string.chat_message_pin),
            topOf(R.string.chat_translate),
            topOf(R.string.chat_edit),
            topOf(R.string.chat_copy),
            topOf(R.string.chat_forward),
            topOf(R.string.chat_revoke),
            topOf(R.string.chat_delete),
        )
        assertTrue(
            "动作面板顺序应为 回复 < 查看回复 < 置顶 < 翻译 < 编辑 < 复制 < 转发 < 撤回 < 删除，实测 $orderedTops",
            orderedTops.zipWithNext().all { (first, second) -> first < second },
        )
        compose.onAllNodesWithText(context.getString(R.string.chat_translate)).assertCountEquals(1)
        compose.onAllNodesWithText(context.getString(R.string.chat_ai_section_context)).assertCountEquals(0)
    }

    @Test
    fun `secret chat hides translate slot in sheet`() {
        val message = Message(
            id = "m-secret",
            chatId = "c1",
            senderId = "u2",
            content = "secret message",
            type = MessageType.TEXT,
            timestamp = System.currentTimeMillis(),
            status = MessageStatus.SENT,
        )
        val state = ChatDetailUiState(
            currentUserId = "u1",
            isSecretChat = true,
            aiEnabled = true,
        )
        renderSheet(message = message, state = state)

        compose.onAllNodesWithText(context.getString(R.string.chat_translate)).assertCountEquals(0)
        compose.onNodeWithText(context.getString(R.string.chat_report)).assertExists()
    }
}
