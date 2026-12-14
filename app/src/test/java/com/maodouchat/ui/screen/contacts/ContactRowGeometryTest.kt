package com.maodouchat.ui.screen.contacts

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.core.model.User
import com.maodouchat.ui.theme.MaodouDesign
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 联系人行几何守卫（通讯录重做口径）：
 * 行高 68dp、头像 48dp 位于左 16 / 上 10、文本列起点 76dp、分隔线缩进 76dp
 * （16 行边距 + 48 头像 + 12 间距）、右侧发消息/通话快捷图标可点。
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class ContactRowGeometryTest {

    @get:Rule
    val compose = createComposeRule()

    private fun setRow(onOpenChat: () -> Unit = {}, onVoiceCall: () -> Unit = {}) {
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(360.dp)) {
                    Column {
                        ContactItem(
                            user = User(id = "u1", name = "Alice", isOnline = true),
                            onClick = {},
                            onOpenChat = onOpenChat,
                            onVoiceCall = onVoiceCall
                        )
                        ContactDivider()
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `contact row is 68dp with a 48dp avatar at 16_10`() {
        setRow()
        val row = compose.onNodeWithTag(ContactRowTestTag).getUnclippedBoundsInRoot()
        assertEquals("行高", 68f, (row.bottom - row.top).value, 0.5f)

        val avatar = compose.onNodeWithText("A", useUnmergedTree = true)
            .onParent()
            .getUnclippedBoundsInRoot()
        assertEquals("头像左边距", 16f, avatar.left.value, 0.5f)
        assertEquals("头像上边距", 10f, avatar.top.value, 0.5f)
        assertEquals("头像直径", 48f, (avatar.right - avatar.left).value, 0.5f)
    }

    @Test
    fun `text column starts at 76dp and divider is indented to 76dp`() {
        setRow()
        val name = compose.onNodeWithText("Alice", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals("文本列起点", 76f, name.left.value, 0.5f)

        val divider = compose.onNodeWithTag(ContactRowDividerTestTag).getUnclippedBoundsInRoot()
        assertEquals("分隔线缩进", 76f, divider.left.value, 0.5f)
    }

    @Test
    fun `quick message and call icons fire their callbacks`() {
        var chat = 0
        var call = 0
        setRow(onOpenChat = { chat++ }, onVoiceCall = { call++ })
        val context = ApplicationProvider.getApplicationContext<Context>()

        compose.onNodeWithContentDescription(context.getString(R.string.contacts_quick_message)).performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.contacts_quick_call)).performClick()
        assertEquals("发消息快捷图标点击次数", 1, chat)
        assertEquals("通话快捷图标点击次数", 1, call)
    }

    @Test
    fun `avatar token matches the 48dp contact row spec`() {
        assertEquals(48f, MaodouDesign.Size.contactRowAvatar.value, 0.01f)
        assertEquals(68f, MaodouDesign.Size.contactListRowHeight.value, 0.01f)
    }
}
