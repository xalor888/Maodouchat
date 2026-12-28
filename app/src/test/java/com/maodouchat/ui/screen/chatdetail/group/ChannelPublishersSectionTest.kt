package com.maodouchat.ui.screen.chatdetail.group

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.domain.groups.ChannelPublisherPolicy
import com.maodouchat.domain.groups.ChannelPublisherSettings
import com.maodouchat.domain.groups.GroupMemberUi
import com.maodouchat.ui.theme.LightChatPalette
import com.maodouchat.ui.theme.LocalChatPalette
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChannelPublishersSectionTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun sampleMembers(): List<GroupMemberUi> = listOf(
        GroupMemberUi(userId = "u_owner", name = "Alice", role = "OWNER"),
        GroupMemberUi(userId = "u_admin", name = "Bob", role = "ADMIN", title = "Editor"),
        GroupMemberUi(userId = "u_sub", name = "Carol", role = "MEMBER"),
    )

    @Test
    fun `card shows counts publisher summary admission note signature preview and wires manage button`() {
        var manageClicks = 0
        val roster = ChannelPublisherPolicy.buildRoster(sampleMembers())
        compose.setContent {
            CompositionLocalProvider(LocalChatPalette provides LightChatPalette) {
                ChannelPublishersCard(
                    roster = roster,
                    settings = ChannelPublisherSettings(signMessages = true, includeCustomTitle = true),
                    canToggleSignature = true,
                    canManagePublishers = true,
                    enabled = true,
                    statusMessage = null,
                    onSignMessagesChange = {},
                    onIncludeTitleChange = {},
                    onManageClick = { manageClicks++ },
                )
            }
        }

        val adminText = context.resources.getQuantityString(R.plurals.channel_publishers_admin_count, 1, 1)
        val subText = context.resources.getQuantityString(R.plurals.channel_publishers_subscriber_count, 1, 1)
        val roleOwner = context.getString(R.string.group_detail_role_owner)
        val preview = context.getString(R.string.channel_publishers_signature_preview, "Alice · $roleOwner")

        compose.onNodeWithText(adminText).assertIsDisplayed()
        compose.onNodeWithText(subText).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.channel_publishers_summary_owner_and_admins)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.channel_publishers_server_admission_note)).assertIsDisplayed()
        compose.onNodeWithText(preview).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.channel_publishers_manage_action)).performClick()
        assertEquals(1, manageClicks)
    }

    @Test
    fun `non-owner card shows owner-only management hint`() {
        val roster = ChannelPublisherPolicy.buildRoster(sampleMembers())
        compose.setContent {
            CompositionLocalProvider(LocalChatPalette provides LightChatPalette) {
                ChannelPublishersCard(
                    roster = roster,
                    settings = ChannelPublisherSettings(signMessages = false),
                    canToggleSignature = true,
                    canManagePublishers = false,
                    enabled = true,
                    statusMessage = null,
                    onSignMessagesChange = {},
                    onIncludeTitleChange = {},
                    onManageClick = {},
                )
            }
        }

        compose.onNodeWithText(context.getString(R.string.channel_publishers_owner_only_manage_hint)).assertIsDisplayed()
    }

    @Test
    fun `dialog lets owner promote demote and edit title`() {
        val promoted = mutableListOf<String>()
        val demoted = mutableListOf<String>()
        val titled = mutableListOf<String>()
        val roster = ChannelPublisherPolicy.buildRoster(sampleMembers())

        compose.setContent {
            CompositionLocalProvider(LocalChatPalette provides LightChatPalette) {
                ChannelPublishersDialog(
                    roster = roster,
                    query = "",
                    canManagePublishers = true,
                    isUpdating = false,
                    onQueryChange = {},
                    onPromotePublisher = { promoted += it },
                    onDemotePublisher = { demoted += it },
                    onEditTitle = { titled += it.userId },
                    onDismiss = {},
                )
            }
        }

        compose.onNodeWithText("Alice").assertIsDisplayed()
        compose.onNodeWithText("Bob").assertIsDisplayed()
        val adminCapability = "${context.getString(R.string.channel_publishers_capability_admin)} · Editor"
        compose.onNodeWithText(adminCapability).assertIsDisplayed()
        val setTitleLabel = context.getString(R.string.channel_publishers_set_title_action)
        val demoteLabel = context.getString(R.string.channel_publishers_demote_action)
        val promoteLabel = context.getString(R.string.channel_publishers_promote_action)

        compose.onNode(hasScrollAction()).performScrollToNode(hasText(setTitleLabel))
        compose.onNodeWithText(setTitleLabel).performClick()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(demoteLabel))
        compose.onNodeWithText(demoteLabel).performClick()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Carol"))
        compose.onNodeWithText("Carol").assertIsDisplayed()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(promoteLabel))
        compose.onNodeWithText(promoteLabel).performClick()

        assertEquals(listOf("u_admin"), titled)
        assertEquals(listOf("u_admin"), demoted)
        assertEquals(listOf("u_sub"), promoted)
    }

    @Test
    fun `dialog hides role actions for non-owner and renders empty search state`() {
        val emptyFiltered = ChannelPublisherPolicy.buildRoster(sampleMembers(), query = "nonexistent")
        compose.setContent {
            CompositionLocalProvider(LocalChatPalette provides LightChatPalette) {
                ChannelPublishersDialog(
                    roster = emptyFiltered,
                    query = "nonexistent",
                    canManagePublishers = false,
                    isUpdating = false,
                    onQueryChange = {},
                    onPromotePublisher = {},
                    onDemotePublisher = {},
                    onEditTitle = {},
                    onDismiss = {},
                )
            }
        }

        compose.onNodeWithText(context.getString(R.string.channel_publishers_no_matches)).assertIsDisplayed()
        compose.onAllNodesWithText(context.getString(R.string.channel_publishers_promote_action)).assertCountEquals(0)
        compose.onAllNodesWithText(context.getString(R.string.channel_publishers_demote_action)).assertCountEquals(0)
    }

    @Test
    fun `card hides include title toggle and signature preview when signMessages is false`() {
        val roster = ChannelPublisherPolicy.buildRoster(sampleMembers())
        compose.setContent {
            CompositionLocalProvider(LocalChatPalette provides LightChatPalette) {
                ChannelPublishersCard(
                    roster = roster,
                    settings = ChannelPublisherSettings(signMessages = false, includeCustomTitle = true),
                    canToggleSignature = true,
                    canManagePublishers = true,
                    enabled = true,
                    statusMessage = null,
                    onSignMessagesChange = {},
                    onIncludeTitleChange = {},
                    onManageClick = {},
                )
            }
        }

        val roleOwner = context.getString(R.string.group_detail_role_owner)
        val preview = context.getString(R.string.channel_publishers_signature_preview, "Alice · $roleOwner")
        compose.onNodeWithText(context.getString(R.string.channel_publishers_include_title_title)).assertDoesNotExist()
        compose.onNodeWithText(preview).assertDoesNotExist()
    }

    @Test
    fun `card falls back to sample name and admin role when owner is missing`() {
        val roster = ChannelPublisherPolicy.buildRoster(
            listOf(GroupMemberUi(userId = "u_admin", name = "Bob", role = "ADMIN")),
        )
        compose.setContent {
            CompositionLocalProvider(LocalChatPalette provides LightChatPalette) {
                ChannelPublishersCard(
                    roster = roster,
                    settings = ChannelPublisherSettings(signMessages = true, includeCustomTitle = true),
                    canToggleSignature = true,
                    canManagePublishers = false,
                    enabled = true,
                    statusMessage = null,
                    onSignMessagesChange = {},
                    onIncludeTitleChange = {},
                    onManageClick = {},
                )
            }
        }

        val sampleName = context.getString(R.string.channel_publishers_signature_sample_name)
        val roleAdmin = context.getString(R.string.group_detail_role_admin)
        val preview = context.getString(R.string.channel_publishers_signature_preview, "$sampleName · $roleAdmin")
        compose.onNodeWithText(preview).assertIsDisplayed()
    }

    @Test
    fun `card disables manage button when updating and exposes polite live region status`() {
        val roster = ChannelPublisherPolicy.buildRoster(sampleMembers())
        val savedMessage = context.getString(R.string.channel_publishers_signature_saved)
        compose.setContent {
            CompositionLocalProvider(LocalChatPalette provides LightChatPalette) {
                ChannelPublishersCard(
                    roster = roster,
                    settings = ChannelPublisherSettings(signMessages = true, includeCustomTitle = false),
                    canToggleSignature = true,
                    canManagePublishers = true,
                    enabled = false,
                    statusMessage = savedMessage,
                    onSignMessagesChange = {},
                    onIncludeTitleChange = {},
                    onManageClick = {},
                )
            }
        }

        val isPoliteLiveRegion = SemanticsMatcher.expectValue(
            SemanticsProperties.LiveRegion,
            LiveRegionMode.Polite,
        )
        compose.onNodeWithText(context.getString(R.string.channel_publishers_manage_action)).assertIsNotEnabled()
        compose.onNodeWithText(savedMessage).assertIsDisplayed().assert(isPoliteLiveRegion)
    }

    @Test
    fun `dialog disables role actions while updating`() {
        val roster = ChannelPublisherPolicy.buildRoster(sampleMembers())
        compose.setContent {
            CompositionLocalProvider(LocalChatPalette provides LightChatPalette) {
                ChannelPublishersDialog(
                    roster = roster,
                    query = "",
                    canManagePublishers = true,
                    isUpdating = true,
                    onQueryChange = {},
                    onPromotePublisher = {},
                    onDemotePublisher = {},
                    onEditTitle = {},
                    onDismiss = {},
                )
            }
        }

        val setTitleLabel = context.getString(R.string.channel_publishers_set_title_action)
        val demoteLabel = context.getString(R.string.channel_publishers_demote_action)
        val promoteLabel = context.getString(R.string.channel_publishers_promote_action)

        compose.onNode(hasScrollAction()).performScrollToNode(hasText(setTitleLabel))
        compose.onNodeWithText(setTitleLabel).assertIsNotEnabled()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(demoteLabel))
        compose.onNodeWithText(demoteLabel).assertIsNotEnabled()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(promoteLabel))
        compose.onNodeWithText(promoteLabel).assertIsNotEnabled()
    }

    @Test
    fun `dialog shows empty admins and subscribers states when unfiltered`() {
        val roster = ChannelPublisherPolicy.buildRoster(
            listOf(GroupMemberUi(userId = "u_owner", name = "Alice", role = "OWNER")),
        )
        compose.setContent {
            CompositionLocalProvider(LocalChatPalette provides LightChatPalette) {
                ChannelPublishersDialog(
                    roster = roster,
                    query = "",
                    canManagePublishers = true,
                    isUpdating = false,
                    onQueryChange = {},
                    onPromotePublisher = {},
                    onDemotePublisher = {},
                    onEditTitle = {},
                    onDismiss = {},
                )
            }
        }

        val noAdmins = context.getString(R.string.channel_publishers_no_admins)
        val noSubscribers = context.getString(R.string.channel_publishers_no_subscribers)
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(noAdmins))
        compose.onNodeWithText(noAdmins).assertIsDisplayed()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(noSubscribers))
        compose.onNodeWithText(noSubscribers).assertIsDisplayed()
    }

    @Test
    fun `channel publishers section stays split into focused files`() {
        val repoRoot = generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile }
            ?: error("Repository root with settings.gradle.kts not found")
        val chatDetailDir = File(repoRoot, "app/src/main/java/com/maodouchat/ui/screen/chatdetail")
        val splitFiles = listOf(
            "ChannelPublisherSettingsState.kt",
            "group/ChannelPublishersSection.kt",
            "group/ChannelPublishersCard.kt",
            "group/ChannelPublishersDialog.kt",
        )
        splitFiles.forEach { relativePath ->
            val file = File(chatDetailDir, relativePath)
            assertTrue("Expected $relativePath to exist", file.isFile)
            val lineCount = file.readLines().size
            assertTrue("$relativePath should stay under 400 lines, got $lineCount", lineCount < 400)
        }
    }
}
