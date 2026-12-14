package com.maodouchat.ui.screen.chatlist

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.User
import com.maodouchat.ui.theme.MaodouDesign
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class ChatListRowVisualStateTest {

    @get:Rule
    val compose = createComposeRule()

    private fun chat(
        id: String,
        time: Long = 1_797_200_000_000L,
        pinned: Boolean = false,
        unread: Int = 0,
        muted: Boolean = false,
        lastMessage: String = "hello",
    ) = Chat(
        id = id,
        participants = listOf(User(id = "peer-$id", name = "Alice")),
        lastMessage = lastMessage,
        lastMessageTime = time,
        unreadCount = unread,
        pinnedAt = if (pinned) time else 0L,
        notificationsMuted = muted,
    )

    @Test
    fun `unread title is bold while read title is medium`() {
        assertEquals(androidx.compose.ui.text.font.FontWeight.Bold, chatListTitleWeight(true))
        assertEquals(androidx.compose.ui.text.font.FontWeight.Medium, chatListTitleWeight(false))
    }

    @Test
    fun `pinned row uses a tinted background and selected wins`() {
        lateinit var scheme: androidx.compose.material3.ColorScheme
        compose.setContent {
            MaterialTheme {
                scheme = MaterialTheme.colorScheme
                Box(Modifier.width(360.dp)) {
                    ChatListItem(chat = chat("pinned", pinned = true), onClick = {})
                }
            }
        }
        val pinned = chatListRowBackgroundColor(selected = false, pinned = true, scheme = scheme)
        val normal = chatListRowBackgroundColor(selected = false, pinned = false, scheme = scheme)
        val selected = chatListRowBackgroundColor(selected = true, pinned = true, scheme = scheme)
        assertNotEquals(normal, pinned)
        assertNotEquals(pinned, selected)
    }

    @Test
    fun `muted unread badge is a gray dot without count`() {
        compose.setContent {
            MaterialTheme {
                ChatListUnreadBadge(
                    unreadLabel = "3",
                    notificationsMuted = true,
                    markReadDesc = "mark read",
                    onBadgeClick = {},
                )
            }
        }
        val dot = compose.onNodeWithTag(ChatListMutedDotTestTag, useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(10f, (dot.right - dot.left).value, 0.5f)
        assertEquals(10f, (dot.bottom - dot.top).value, 0.5f)
        compose.onAllNodesWithText("3").assertCountEquals(0)
    }

    @Test
    fun `draft preview uses theme color`() {
        lateinit var scheme: androidx.compose.material3.ColorScheme
        compose.setContent {
            MaterialTheme {
                scheme = MaterialTheme.colorScheme
                Box(Modifier.width(360.dp)) {
                    ChatListItem(
                        chat = chat("draft"),
                        draft = com.maodouchat.data.local.entity.ChatDraftEntity(
                            ownerUserId = "u1",
                            chatId = "draft",
                            text = "unsent draft",
                            updatedAt = 1_797_200_000_000L,
                        ),
                        onClick = {},
                    )
                }
            }
        }
        assertEquals(
            scheme.primary,
            chatListPreviewColor(typing = false, hasDraft = true, scheme = scheme),
        )
        assertNotEquals(
            scheme.onSurfaceVariant,
            chatListPreviewColor(typing = false, hasDraft = true, scheme = scheme),
        )
    }

    @Test
    fun `divider starts at 83dp`() {
        compose.setContent {
            MaterialTheme {
                Column(Modifier.width(360.dp).testTag(ROW_TAG)) {
                    ChatListItem(chat = chat("divider"), onClick = {})
                    HorizontalDivider(
                        modifier = Modifier
                            .padding(start = MaodouDesign.Spacing.chatListDividerStart)
                            .testTag(DIVIDER_TAG),
                    )
                }
            }
        }
        val row = compose.onNodeWithTag(ROW_TAG).getUnclippedBoundsInRoot()
        val divider = compose.onNodeWithTag(DIVIDER_TAG).getUnclippedBoundsInRoot()
        assertEquals(83f, (divider.left - row.left).value, 0.5f)
    }

    @Test
    fun `sections cover pinned today yesterday this week and earlier`() {
        val now = 1_797_200_000_000L
        val day = 86_400_000L
        val chats = listOf(
            chat("pinned", time = now - 10 * day, pinned = true),
            chat("today", time = now),
            chat("yesterday", time = now - day),
            chat("week", time = now - 3 * day),
            chat("earlier", time = now - 10 * day),
        )
        val sections = buildChatListSections(chats, nowMs = now)
        assertEquals(
            listOf(
                ChatListSectionBucket.PINNED,
                ChatListSectionBucket.TODAY,
                ChatListSectionBucket.YESTERDAY,
                ChatListSectionBucket.THIS_WEEK,
                ChatListSectionBucket.EARLIER,
            ),
            sections.map { it.bucket },
        )
        assertEquals(listOf("pinned", "today", "yesterday", "week", "earlier"), sections.flatMap { s -> s.chats.map { it.id } })
    }

    private companion object {
        const val ROW_TAG = "chatListVisualRow"
        const val DIVIDER_TAG = "chatListVisualDivider"
    }
}
