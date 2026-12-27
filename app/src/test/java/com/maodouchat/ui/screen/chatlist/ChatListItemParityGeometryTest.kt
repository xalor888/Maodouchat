package com.maodouchat.ui.screen.chatlist

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.User
import com.maodouchat.domain.conversation.ChatListLayoutMode
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 表 1 A 组几何：头像 56dp、行左 11 + 头像 56 + 间距 16、行高容得下头像、FAB 48dp 且右 20 / 下 14、
 * 置顶钉 14dp，以及标题/副标题/时间戳/未读徽章四组字号。
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class ChatListItemParityGeometryTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `chat list avatar is 56dp`() {
        compose.setContent {
            MaterialTheme {
                Avatar(
                    modifier = Modifier.testTag(AVATAR_TAG),
                    name = "Alice",
                    size = AvatarSize.CHAT_LIST
                )
            }
        }

        val bounds = compose.onNodeWithTag(AVATAR_TAG).getUnclippedBoundsInRoot()
        assertEquals(56f, (bounds.right - bounds.left).value, 0.5f)
        assertEquals(56f, (bounds.bottom - bounds.top).value, 0.5f)
    }

    @Test
    fun `title starts after 11 + 56 + 16 and row fits the avatar`() {
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(360.dp).testTag(ROW_TAG)) {
                    ChatListItem(
                        chat = Chat(
                            id = "chat-1",
                            participants = listOf(User(id = "peer-1", name = "Alice")),
                            lastMessage = "hello",
                            unreadCount = 3
                        ),
                        onClick = {}
                    )
                }
            }
        }

        val row = compose.onNodeWithTag(ROW_TAG).getUnclippedBoundsInRoot()
        val title = compose.onNodeWithText("Alice", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(83f, (title.left - row.left).value, 0.5f)
        val rowHeight = (row.bottom - row.top).value
        assertEquals("row height must match TG heightDefault 70dp", 70f, rowHeight, 0.5f)
    }

    @Test
    fun `three-line mode uses 76dp row height and wraps long preview to two lines`() {
        val longPreview = "A very long message preview that should wrap onto a second line in three-line layout mode without being clipped."
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(360.dp).testTag(ROW_TAG)) {
                    ChatListItem(
                        chat = Chat(
                            id = "chat-3",
                            participants = listOf(User(id = "peer-3", name = "Alice")),
                            lastMessage = longPreview,
                        ),
                        layoutMode = ChatListLayoutMode.THREE_LINE,
                        onClick = {}
                    )
                }
            }
        }

        val row = compose.onNodeWithTag(ROW_TAG).getUnclippedBoundsInRoot()
        val title = compose.onNodeWithText("Alice", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val preview = compose.onNodeWithText(longPreview, useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(83f, (title.left - row.left).value, 0.5f)
        assertEquals("row height must match TG heightThreeLines 76dp", 76f, (row.bottom - row.top).value, 0.5f)
        val previewHeight = (preview.bottom - preview.top).value
        assertTrue("three-line preview should render two lines, measured ${previewHeight}dp", previewHeight >= 30f)
    }

    @Test
    fun `fab is 48dp and sits 20dp from end and 14dp from bottom`() {
        compose.setContent {
            MaterialTheme {
                Scaffold(
                    modifier = Modifier.fillMaxSize().testTag(ROOT_TAG),
                    contentWindowInsets = ChatListContentWindowInsets,
                    floatingActionButton = {
                        ChatListFab(
                            state = ChatListUiState(),
                            viewModel = mockk(relaxed = true),
                            liquidGlass = false,
                            notifUnread = 0,
                            bottomBarOverlays = false,
                            showCreateMenu = false,
                            showBatchDeleteConfirm = false,
                            showThirdPartyServerDialog = false,
                            onShowCreateMenuChange = {},
                            onShowBatchDeleteConfirmChange = {},
                            onShowThirdPartyServerDialogChange = {},
                            onNavigateToTab = {},
                            onOpenGlobalSearch = {},
                            onOpenNotificationCenter = {},
                            onOpenScan = {}
                        )
                    }
                ) { padding ->
                    Box(Modifier.fillMaxSize().padding(padding))
                }
            }
        }

        val root = compose.onNodeWithTag(ROOT_TAG).getUnclippedBoundsInRoot()
        val fab = compose.onNodeWithTag(ChatListFabTestTag).getUnclippedBoundsInRoot()
        assertEquals(48f, (fab.right - fab.left).value, 0.5f)
        assertEquals(48f, (fab.bottom - fab.top).value, 0.5f)
        assertEquals(20f, (root.right - fab.right).value, 0.5f)
        assertEquals(14f, (root.bottom - fab.bottom).value, 0.5f)
    }

    /**
     * TG 会话行内联置顶钉用的是 `msg_pin_mini`，各密度内在尺寸为 mdpi 14×14 / hdpi 21×21 /
     * xhdpi 28×28 / xxhdpi 42×42（`reference/Telegram/TMessagesProj/src/main/res/` 下各 `drawable-*`
     * 目录里的 `msg_pin_mini.webp`），
     * 即 14dp；绘制点见 `ui/Cells/DialogCell.java` 时间带里的 `dialogs_pinnedDrawable2`。
     * 改前 Maodouchat 是 13dp（表 1 该行原标「未定位」）。
     */
    @Test
    fun `pinned icon matches TG msg_pin_mini intrinsic size of 14dp`() {
        val pinLabel = ApplicationProvider.getApplicationContext<Context>().getString(R.string.chat_pin)
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(360.dp).testTag(ROW_TAG)) {
                    ChatListItem(
                        chat = Chat(
                            id = "chat-pin",
                            participants = listOf(User(id = "peer-1", name = "Alice")),
                            lastMessage = "hello",
                            pinnedAt = 1_700_000_000_000L
                        ),
                        onClick = {}
                    )
                }
            }
        }

        val pin = compose
            .onNodeWithContentDescription(pinLabel, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertEquals(14f, (pin.right - pin.left).value, 0.5f)
        assertEquals(14f, (pin.bottom - pin.top).value, 0.5f)
    }

    /** 表 1 A 组字号：标题 17sp、副标题 16sp、时间戳 12sp、未读徽章 13sp Bold。 */
    @Test
    fun `chat list typography matches TG sizes`() {
        assertEquals(17f, ChatListTitleStyle.fontSize.value, 0.01f)
        assertEquals(16f, ChatListSubtitleStyle.fontSize.value, 0.01f)
        assertEquals(12f, ChatListTimeStyle.fontSize.value, 0.01f)
        assertEquals(13f, ChatListBadgeStyle.fontSize.value, 0.01f)
        assertEquals(FontWeight.Bold, ChatListBadgeStyle.fontWeight)
    }

    private companion object {
        const val AVATAR_TAG = "chatListParityAvatar"
        const val ROW_TAG = "chatListParityRow"
        const val ROOT_TAG = "chatListParityRoot"
    }
}
