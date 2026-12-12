package com.maodouchat.ui.screen.contacts

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.User
import com.maodouchat.ui.theme.MaodouDesign
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 联系人行几何守卫（表 1 E 组）。
 *
 * TG 依据（v13.4.4，`reference/Telegram`）：
 * - `ui/Adapters/ContactsAdapter.java:478` 建 `UserCell` 时调 `setCallCellStyle(58)`；
 * - `:562` 在默认时间排序下把头像 padding 覆盖为 `setAvatarPadding(7, 1)`；
 * - 于是 `ui/Cells/UserCell.java:490` 的头像为 44×44、左缘 dp(8 + padding)，
 *   实际 padding = 7 → 左缘 14、上缘 6；
 * - 文本列 `ui/Cells/UserCell.java:250` 为 dp(64 + 7 + 1) = 72；
 * - 行高 `ui/Cells/UserCell.java:501` 的 `callCellStyle ? 56 : 58`。
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class ContactRowGeometryTest {

    @get:Rule
    val compose = createComposeRule()

    private fun setRow() {
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(360.dp).testTag(ROW_TAG)) {
                    ContactItem(user = User(id = "u1", name = "Alice", isOnline = true), onClick = {})
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `contact row is 56dp with a 44dp avatar at 14,6`() {
        setRow()
        val row = compose.onNodeWithTag(ROW_TAG).getUnclippedBoundsInRoot()
        assertEquals("行高", 56f, (row.bottom - row.top).value, 0.5f)

        // 头像没有 contentDescription（首字母分支），用首字母文本的父节点取头像容器。
        val avatar = compose.onNodeWithText("A", useUnmergedTree = true)
            .onParent()
            .getUnclippedBoundsInRoot()
        assertEquals("头像左边距", 14f, avatar.left.value, 0.5f)
        assertEquals("头像上边距", 6f, avatar.top.value, 0.5f)
        assertEquals("头像直径", 44f, (avatar.right - avatar.left).value, 0.5f)
    }

    @Test
    fun `text column starts at 72dp`() {
        setRow()
        val name = compose.onNodeWithText("Alice", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals("文本列起点", 72f, name.left.value, 0.5f)
    }

    @Test
    fun `avatar token matches the TG callCellStyle size`() {
        assertEquals(44f, MaodouDesign.Size.contactRowAvatar.value, 0.01f)
    }

    private companion object {
        const val ROW_TAG = "contactRow"
    }
}
