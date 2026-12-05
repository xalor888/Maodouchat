package com.maodouchat.ui.screen.chatlist

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.User
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 表 1 A 组几何：头像 56dp、行左 11 + 头像 56 + 间距 16、行高容得下头像、FAB 48dp 且右 20 / 下 14。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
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
        assertEquals("row height must fit 56dp avatar + 2x9dp inset", 74f, rowHeight, 0.5f)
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

    private companion object {
        const val AVATAR_TAG = "chatListParityAvatar"
        const val ROW_TAG = "chatListParityRow"
        const val ROOT_TAG = "chatListParityRoot"
    }
}
