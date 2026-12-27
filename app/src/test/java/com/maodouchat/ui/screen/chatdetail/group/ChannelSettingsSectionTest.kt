package com.maodouchat.ui.screen.chatdetail.group

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.domain.groups.ChannelDiscussionCandidate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChannelSettingsSectionTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `invalid username draft disables save and displays inline error`() {
        compose.setContent {
            ChannelUsernameCard(
                draft = "ab",
                savedUsername = null,
                publicLink = null,
                enabled = true,
                saving = false,
                statusMessage = null,
                errorMessage = null,
                onDraftChange = {},
                onSave = {},
                onClear = {},
                onCopyLink = {},
                onShareLink = {},
                onPreview = {},
            )
        }

        compose.onNodeWithText(context.getString(R.string.channel_username_invalid)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.common_save)).assertIsNotEnabled()
    }

    @Test
    fun `saved username shows public link and wires copy share preview clear`() {
        var copies = 0
        var shares = 0
        var previews = 0
        var clears = 0
        compose.setContent {
            ChannelUsernameCard(
                draft = "maodou_news",
                savedUsername = "maodou_news",
                publicLink = "https://chat.mdou.me/ch/maodou_news",
                enabled = true,
                saving = false,
                statusMessage = null,
                errorMessage = null,
                onDraftChange = {},
                onSave = {},
                onClear = { clears++ },
                onCopyLink = { copies++ },
                onShareLink = { shares++ },
                onPreview = { previews++ },
            )
        }

        compose.onNodeWithText("https://chat.mdou.me/ch/maodou_news").assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.common_save)).assertIsNotEnabled()
        compose.onNodeWithText(context.getString(R.string.public_channel_copy_link)).performClick()
        compose.onNodeWithText(context.getString(R.string.public_channel_share)).performClick()
        compose.onNodeWithText(context.getString(R.string.channel_username_preview_action)).performClick()
        compose.onNodeWithText(context.getString(R.string.channel_username_clear_action)).performClick()
        assertEquals(1, copies)
        assertEquals(1, shares)
        assertEquals(1, previews)
        assertEquals(1, clears)
    }

    @Test
    fun `valid changed username draft enables save`() {
        var saves = 0
        compose.setContent {
            ChannelUsernameCard(
                draft = "new_channel",
                savedUsername = "old_channel",
                publicLink = "https://chat.mdou.me/ch/old_channel",
                enabled = true,
                saving = false,
                statusMessage = null,
                errorMessage = null,
                onDraftChange = {},
                onSave = { saves++ },
                onClear = {},
                onCopyLink = {},
                onShareLink = {},
                onPreview = {},
            )
        }

        compose.onNodeWithText(context.getString(R.string.common_save)).assertIsEnabled().performClick()
        assertEquals(1, saves)
    }

    @Test
    fun `discussion card reflects owner bound and read-only states`() {
        var opens = 0
        var unbinds = 0
        compose.setContent {
            ChannelDiscussionGroupCard(
                loading = false,
                boundGroupLabel = "Product Chat",
                isOwner = true,
                enabled = true,
                statusMessage = null,
                errorMessage = null,
                onOpenPicker = { opens++ },
                onRequestUnbind = { unbinds++ },
            )
        }

        compose.onNodeWithText(context.getString(R.string.channel_discussion_bound_subtitle, "Product Chat")).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.channel_discussion_change_action)).performClick()
        compose.onNodeWithText(context.getString(R.string.channel_discussion_unlink_action)).performClick()
        assertEquals(1, opens)
        assertEquals(1, unbinds)
    }

    @Test
    fun `discussion card hides mutation buttons for non-owner`() {
        compose.setContent {
            ChannelDiscussionGroupCard(
                loading = false,
                boundGroupLabel = null,
                isOwner = false,
                enabled = true,
                statusMessage = null,
                errorMessage = null,
                onOpenPicker = {},
                onRequestUnbind = {},
            )
        }

        compose.onNodeWithText(context.getString(R.string.channel_discussion_unbound)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.channel_discussion_owner_only_hint)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.channel_discussion_link_action)).assertDoesNotExist()
    }

    @Test
    fun `picker dialog marks current group and selects candidate`() {
        var picked: ChannelDiscussionCandidate? = null
        compose.setContent {
            ChannelDiscussionPickerDialog(
                candidates = listOf(
                    ChannelDiscussionCandidate("grp_1", "Alpha"),
                    ChannelDiscussionCandidate("grp_2", "Beta"),
                ),
                loading = false,
                errorMessage = null,
                boundGroupId = "grp_1",
                saving = false,
                onDismiss = {},
                onSelect = { picked = it },
            )
        }

        compose.onNodeWithText("✓").assertIsDisplayed()
        compose.onNodeWithText("Beta").performClick()
        assertEquals(ChannelDiscussionCandidate("grp_2", "Beta"), picked)
    }

    @Test
    fun `unbind dialog invokes confirm and dismiss`() {
        var confirms = 0
        var dismisses = 0
        compose.setContent {
            ChannelDiscussionUnbindDialog(
                saving = false,
                onDismiss = { dismisses++ },
                onConfirm = { confirms++ },
            )
        }

        compose.onNodeWithText(context.getString(R.string.channel_discussion_unlink_action)).performClick()
        compose.onNodeWithText(context.getString(R.string.common_cancel)).performClick()
        assertEquals(1, confirms)
        assertEquals(1, dismisses)
    }
}
