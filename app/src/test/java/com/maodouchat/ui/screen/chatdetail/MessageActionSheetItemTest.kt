package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.R
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 面板项副标题守卫：13sp 副标题（TG ActionBarMenuSubItem 口径）独立成行，
 * 行高必须比无副标题的同一行更高。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MessageActionSheetItemTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `subtitle adds a second line under the label`() {
        compose.setContent {
            Column {
                Box(Modifier.testTag("plain")) {
                    MessageActionSheetItem(label = "撤回", onClick = {})
                }
                Box(Modifier.testTag("subtitled")) {
                    MessageActionSheetItem(label = "撤回", subtitle = "剩余 4 分钟", onClick = {})
                }
            }
        }

        compose.onNodeWithText("剩余 4 分钟").assertIsDisplayed()
        val plainBounds = compose.onNodeWithTag("plain").getUnclippedBoundsInRoot()
        val subtitledBounds = compose.onNodeWithTag("subtitled").getUnclippedBoundsInRoot()
        val plainHeight = plainBounds.bottom - plainBounds.top
        val subtitledHeight = subtitledBounds.bottom - subtitledBounds.top
        assertTrue(
            "带副标题的行应比无副标题行高出 13sp 行高，实测 $plainHeight → $subtitledHeight",
            subtitledHeight - plainHeight >= 14.dp,
        )
    }

    @Test
    fun `disabled item blocks click and keeps subtitle visible`() {
        var clicks = 0
        compose.setContent {
            MessageActionSheetItem(
                label = "翻译…",
                subtitle = "本会话 AI 已关闭",
                enabled = false,
                onClick = { clicks++ },
            )
        }

        compose.onNodeWithText("本会话 AI 已关闭").assertIsDisplayed()
        compose.onNodeWithText("翻译…").performClick()
        assertEquals(0, clicks)
    }

    @Test
    fun `view replies and disabled translate render contextual subtitles`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val msg = Message(id = "m1", chatId = "c1", senderId = "u1", content = "hi", type = MessageType.TEXT)
        compose.setContent {
            Column {
                ChatDetailMessageViewRepliesAction(replyCount = 3, onClick = {})
                ChatDetailMessageTranslateAction(
                    message = msg,
                    state = ChatDetailUiState(currentUserId = "u1", aiEnabled = false),
                    context = context,
                    onMessageToTranslate = {},
                    onMessageToActions = {},
                )
            }
        }

        val replySubtitle = context.resources.getQuantityString(R.plurals.chat_reply_count, 3, 3)
        compose.onNodeWithText(replySubtitle).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.chat_ai_disabled_short)).assertIsDisplayed()
    }
}
