package com.maodouchat.ui.screen.call

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.domain.calls.CallLogEntry
import com.maodouchat.domain.calls.Direction
import com.maodouchat.domain.calls.State
import com.maodouchat.ui.theme.MaodouDesign
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 通话记录行的几何守卫（表 1 D 组）。
 *
 * TG 依据（v13.4.4，`reference/Telegram`）：
 * - 行高 56dp：`ui/Cells/ProfileSearchCell.java:396` 的 `callCellStyle ? dp(56)`；
 * - 头像 44×44、左 14、上 6：`ui/Cells/ProfileSearchCell.java:751` 的 `originalAvatarRect`；
 * - 文本列起点 72dp：`nameLeft = dp(AndroidUtilities.leftBaseline)`（`:458`），
 *   `leftBaseline = isTablet() ? 80 : 72`（`messenger/AndroidUtilities.java:398`），
 *   即头像右缘 58 + 间距 14；
 * - 回拨位 48×48、右 8：`ui/CallLogActivity.java:458` 的 `createFrame(48, 48, ..., 8, 0, 8, 0)`；
 * - 回拨图标 24dp：`drawable/menu_call_create_2_24.xml` / `menu_videocall.xml`。
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class CallHistoryRowGeometryTest {

    @get:Rule
    val compose = createComposeRule()

    private fun entry() = CallLogEntry(
        id = "call-1",
        peerId = "peer-1",
        peerName = "Alice",
        isVideo = false,
        direction = Direction.INCOMING,
        state = State.ANSWERED,
        startedAt = System.currentTimeMillis() - 60_000L,
        durationMs = 42_000L,
    )

    private fun setRow() {
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(360.dp).testTag(ROW_TAG)) {
                    CallHistoryRow(
                        entry = entry(),
                        searchQuery = "",
                        onClick = {},
                        onLongClick = {},
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `row is 56dp tall and avatar starts at 14,6 with 44dp`() {
        setRow()
        val row = compose.onNodeWithTag(ROW_TAG).getUnclippedBoundsInRoot()
        assertEquals("行高", 56f, (row.bottom - row.top).value, 0.5f)

        val avatar = compose.onNodeWithTag(CallHistoryRowAvatarTestTag, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertEquals("头像左边距", 14f, avatar.left.value, 0.5f)
        assertEquals("头像上边距", 6f, avatar.top.value, 0.5f)
        assertEquals("头像直径", 44f, (avatar.right - avatar.left).value, 0.5f)
        assertEquals("头像直径", 44f, (avatar.bottom - avatar.top).value, 0.5f)
    }

    @Test
    fun `text column starts at 72dp`() {
        setRow()
        val title = compose.onNodeWithTag(CallHistoryRowTitleTestTag, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertEquals("文本列起点", 72f, title.left.value, 0.5f)
    }

    @Test
    fun `callback touch target is 48dp with a 24dp icon and 8dp end inset`() {
        setRow()
        val callback = compose.onNodeWithTag(CallHistoryRowCallbackTestTag, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertEquals("回拨位边长", 48f, (callback.right - callback.left).value, 0.5f)
        assertEquals("回拨位右外边距", 8f, 360f - callback.right.value, 0.5f)

        val icon = compose.onNodeWithContentDescription(
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                .targetContext.getString(R.string.missed_calls_callback),
            useUnmergedTree = true
        ).getUnclippedBoundsInRoot()
        assertEquals("回拨图标边长", 24f, (icon.right - icon.left).value, 0.5f)

        assertEquals(24f, MaodouDesign.Size.callHistoryCallbackIcon.value, 0.01f)
        assertEquals(48f, MaodouDesign.Size.callHistoryCallback.value, 0.01f)
        assertEquals(44f, MaodouDesign.Size.callHistoryTile.value, 0.01f)
    }

    private companion object {
        const val ROW_TAG = "callHistoryRow"
    }
}
