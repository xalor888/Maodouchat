package com.maodouchat.ui.screen.chatlist

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.core.model.Chat
import com.maodouchat.domain.conversation.ChatFolder
import com.maodouchat.domain.conversation.ChatFolderRule
import com.maodouchat.domain.conversation.FolderMutedFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChatFolderRuleDialogTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun ruleDialogUpdatesPreviewAndSavesNormalizedRule() {
        var savedRule: ChatFolderRule? = null
        val folder = ChatFolder(id = "work", name = "Work", chatIds = listOf("d1"))
        val chats = listOf(
            Chat(id = "d1", isGroup = false, chatType = "DIRECT", groupName = "Alice"),
            Chat(id = "g1", isGroup = true, chatType = "GROUP", groupName = "Project Alpha", unreadCount = 2),
            Chat(id = "g2", isGroup = true, chatType = "GROUP", groupName = "Coffee", notificationsMuted = true),
        )

        compose.setContent {
            MaterialTheme {
                ChatFolderRuleDialogContent(
                    folder = folder,
                    initialRule = ChatFolderRule(excludedChatIds = setOf("g2")),
                    chats = chats,
                    secretChatIds = emptySet(),
                    currentUserId = "me",
                    onSave = { savedRule = it },
                    onDismiss = {},
                )
            }
        }

        compose.onNodeWithText(context.getString(R.string.chat_folder_rule_type_groups)).performClick()
        compose.onNodeWithText(context.getString(R.string.chat_folder_rule_unread_only)).performClick()
        compose.onNodeWithText(context.getString(R.string.chat_folder_rule_muted_exclude)).performClick()
        compose.onNodeWithText(context.getString(R.string.chat_folder_rule_keyword_label))
            .performTextInput("  Project  ")
        compose.onNodeWithText(context.getString(R.string.chat_folder_rule_clear_excluded))
            .performScrollTo()
            .performClick()
        compose.onNodeWithText(context.getString(R.string.chat_folder_rule_match_count, 2))
            .performScrollTo()
            .assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.chat_folder_rule_save)).performClick()

        assertEquals(
            ChatFolderRule(
                includeGroups = true,
                unreadOnly = true,
                mutedFilter = FolderMutedFilter.EXCLUDE_MUTED,
                keyword = "Project",
                excludedChatIds = emptySet(),
            ),
            savedRule,
        )
    }

    @Test
    fun membershipDialogShowsMultiFolderStatesAndDispatchesToggleAndRemoveAll() {
        val toggled = mutableListOf<String>()
        var removedAll = false
        val chat = Chat(id = "g1", isGroup = true, chatType = "GROUP", groupName = "Core")
        val folders = listOf(
            ChatFolder(id = "f1", name = "Pinned", chatIds = listOf("g1"), sortOrder = 0),
            ChatFolder(id = "f2", name = "Groups", sortOrder = 1),
            ChatFolder(id = "f3", name = "Muted", sortOrder = 2),
        )
        val rules = mapOf(
            "f2" to ChatFolderRule(includeGroups = true),
            "f3" to ChatFolderRule(includeGroups = true, excludedChatIds = setOf("g1")),
        )

        compose.setContent {
            MaterialTheme {
                ChatFolderMembershipDialogContent(
                    chat = chat,
                    folders = folders,
                    folderRules = rules,
                    secretChatIds = emptySet(),
                    currentUserId = "me",
                    onToggleFolder = { toggled += it },
                    onRemoveFromAll = { removedAll = true },
                    onCreateFolder = {},
                    onDismiss = {},
                )
            }
        }

        compose.onNodeWithText("Pinned").assertIsOn()
        compose.onNodeWithText("Groups").assertIsOn()
        compose.onNodeWithText("Muted").assertIsOff()
        compose.onNodeWithText(context.getString(R.string.chat_folder_membership_by_rule)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.chat_folder_membership_excluded)).assertIsDisplayed()

        compose.onNodeWithText("Groups").performClick()
        assertEquals(listOf("f2"), toggled)

        compose.onNodeWithText(context.getString(R.string.chat_folder_remove_from_all)).performClick()
        assertTrue(removedAll)
    }

    @Test
    fun membershipDialogGuardsSecretChats() {
        compose.setContent {
            MaterialTheme {
                ChatFolderMembershipDialogContent(
                    chat = Chat(id = "s1", chatType = "SECRET"),
                    folders = listOf(ChatFolder(id = "f1", name = "Work")),
                    folderRules = emptyMap(),
                    secretChatIds = setOf("s1"),
                    currentUserId = "me",
                    onToggleFolder = {},
                    onRemoveFromAll = {},
                    onCreateFolder = {},
                    onDismiss = {},
                )
            }
        }

        compose.onNodeWithText(context.getString(R.string.chat_folder_secret_not_supported)).assertIsDisplayed()
    }
}
