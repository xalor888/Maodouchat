package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.ui.theme.MaodouDesign
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 长按面板项几何：TG `ui/ActionBar/ActionBarMenuSubItem.java:61` 的 `itemHeight = 48`，
 * `:140` 以 `EXACTLY dp(48)` 测量；`:142` 多行时才放宽到 56dp。
 *
 * MD 用 `MessageActionSheetRowModifier` 显式钉 48dp 下限。Robolectric 的字形度量比设备偏大，
 * 单行项自然高 52dp（设备上 M3 的 48dp 交互下限即 48dp），所以这里断言「落在 48–56dp 区间」，
 * 既守住下限，也守住不会因为 padding 回归而继续长高。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h1600dp")
class MessageActionSheetGeometryTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `every message action row is at least 48dp tall and at most 56dp`() {
        val message = Message(
            id = "m1",
            chatId = "c1",
            senderId = "u1",
            content = "hi",
            status = MessageStatus.SENT,
        )
        compose.setContent {
            val context = LocalContext.current
            Column(modifier = Modifier.width(360.dp)) {
                ChatDetailMessageManageActions(
                    message = message,
                    state = ChatDetailUiState(currentUserId = "u1", chatIsGroup = false),
                    viewModel = mockk(relaxed = true),
                    // 非本人 + 超出编辑窗口：隐藏撤回（唯一带 13sp 副标题的行，单独由
                    // MessageActionSheetItemTest 覆盖），这里只量单行项。
                    isOwn = false,
                    withinEditWindow = false,
                    canForward = true,
                    onMessagesToForward = {},
                    onMessageToRemind = {},
                    onMessageForReadReceipts = {},
                    onEditDraft = {},
                    onMessageToEdit = {},
                    onMessageToRevoke = {},
                    onMessageToReport = {},
                    onMessageToInfo = {},
                    onMessageToDelete = {},
                    onMessageToActions = {},
                )
                ChatDetailMessageCopyActions(
                    message = message,
                    state = ChatDetailUiState(currentUserId = "u1"),
                    context = context,
                    senderName = "Alex",
                    voiceTranscript = null,
                    displayedTranslation = null,
                    chatCopiedMsg = "copied",
                    chatTranslationCopiedMsg = "copied",
                    chatTranscriptCopiedMsg = "copied",
                    chatClipboardMessageLabel = "message",
                    chatClipboardTranslationLabel = "translation",
                    chatClipboardTranscriptLabel = "transcript",
                    onMessageToActions = {},
                )
                ChatDetailMessageAiActions(
                    message = message,
                    state = ChatDetailUiState(currentUserId = "u1", aiEnabled = true),
                    viewModel = mockk(relaxed = true),
                    context = context,
                    voiceTranscript = null,
                    chatAiSurfacesVisible = true,
                    onMessageToTranslate = {},
                    onMessageToAnalyzeImage = {},
                    onMessageToAnalyzeFile = {},
                    onMessageToActions = {},
                )
            }
        }

        val rows = compose.onAllNodes(hasClickAction())
        val heights = rows.fetchSemanticsNodes().indices.map { index ->
            val bounds = rows[index].getUnclippedBoundsInRoot()
            bounds.bottom - bounds.top
        }
        assertTrue("面板项数量异常，实测 ${heights.size} 行", heights.size >= 12)
        heights.forEachIndexed { index, height ->
            assertTrue(
                "第 $index 行高 $height 低于 48dp 下限",
                height >= MaodouDesign.Size.minTouchTarget,
            )
            assertTrue(
                "第 $index 行高 $height 超过 TG 多行值 56dp",
                height <= 56.dp,
            )
        }
    }

    @Test
    fun `action sheet and chat list menu keep telegram floors`() {
        // TG ActionBarMenuSubItem itemHeight 48 / DialogCell setMinimumWidth(160)
        assertEquals(48.dp, MaodouDesign.Size.minTouchTarget)
        assertEquals(160.dp, MaodouDesign.Size.chatListMenuMinWidth)
    }

    @Test
    fun `shared row modifier itself enforces the 48dp floor`() {
        // 空内容高度 = 纯下限：把 heightIn 从 MessageActionSheetRowModifier 拿掉时这里会变 0dp。
        compose.setContent {
            Box(modifier = Modifier.testTag("row").then(MessageActionSheetRowModifier))
        }
        val bounds = compose.onNodeWithTag("row").getUnclippedBoundsInRoot()
        assertEquals(48.dp, bounds.bottom - bounds.top)
    }
}
