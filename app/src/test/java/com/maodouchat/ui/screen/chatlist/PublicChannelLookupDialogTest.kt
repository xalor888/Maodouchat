package com.maodouchat.ui.screen.chatlist

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PublicChannelLookupDialogTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun invalidInputDisablesSubmitAndShowsError() {
        compose.setContent {
            MaterialTheme {
                PublicChannelLookupDialogContent(
                    draft = "ab",
                    recentHandles = emptyList(),
                    showValidationError = true,
                    trustedBaseUrl = "https://chat.mdou.me",
                    onDraftChange = {},
                    onSubmit = {},
                    onSelectRecent = {},
                    onClearRecents = {},
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithText(context.getString(R.string.channel_lookup_invalid)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.channel_lookup_open_action)).assertIsNotEnabled()
    }

    @Test
    fun validLinkEnablesSubmitAndHandlesRecentSelectionAndClear() {
        var submitted = 0
        var selectedRecent: String? = null
        var cleared = false

        compose.setContent {
            MaterialTheme {
                PublicChannelLookupDialogContent(
                    draft = "https://chat.mdou.me/ch/maodou_news",
                    recentHandles = listOf("dev_updates"),
                    showValidationError = false,
                    trustedBaseUrl = "https://chat.mdou.me",
                    onDraftChange = {},
                    onSubmit = { submitted++ },
                    onSelectRecent = { selectedRecent = it },
                    onClearRecents = { cleared = true },
                    onDismiss = {},
                )
            }
        }

        compose.onNodeWithText(context.getString(R.string.channel_lookup_open_action))
            .assertIsEnabled()
            .performClick()
        assertEquals(1, submitted)

        compose.onNodeWithText("@dev_updates").performClick()
        assertEquals("dev_updates", selectedRecent)

        compose.onNodeWithText(context.getString(R.string.channel_lookup_recent_clear)).performClick()
        assertTrue(cleared)
    }

    @Test
    fun searchShortcutDisplaysHandleAndInvokesClick() {
        var clicked = false
        compose.setContent {
            MaterialTheme {
                PublicChannelSearchShortcutRow(
                    username = "maodou_news",
                    onClick = { clicked = true },
                )
            }
        }

        compose.onNodeWithText(
            context.getString(R.string.channel_lookup_shortcut_title, "maodou_news"),
        ).assertIsDisplayed().performClick()
        assertTrue(clicked)
    }
}
