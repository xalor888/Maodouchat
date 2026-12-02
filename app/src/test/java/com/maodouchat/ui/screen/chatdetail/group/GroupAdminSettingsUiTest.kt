package com.maodouchat.ui.screen.chatdetail.group

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.R
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class GroupAdminSettingsUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun memberLimitRowShowsDefaultAndRange() {
        compose.setContent {
            GroupMemberLimitRow(
                memberLimit = null,
                defaultLimit = 50,
                canManage = true,
                enabled = true,
                onClick = {},
            )
        }

        compose.onNodeWithText(context.getString(R.string.group_member_limit)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.group_member_limit_default_value, 50))
            .assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.group_member_limit_hint, 2, 50))
            .assertIsDisplayed()
    }

    @Test
    fun memberLimitRowShowsCurrentAndDefault() {
        compose.setContent {
            GroupMemberLimitRow(
                memberLimit = 12,
                defaultLimit = 50,
                canManage = true,
                enabled = true,
                onClick = {},
            )
        }

        compose.onNodeWithText(context.getString(R.string.group_member_limit_value, 12, 50))
            .assertIsDisplayed()
    }

    @Test
    fun memberLimitRowIsReadOnlyForOrdinaryMembers() {
        compose.setContent {
            GroupMemberLimitRow(
                memberLimit = null,
                defaultLimit = 50,
                canManage = false,
                enabled = true,
                onClick = {},
            )
        }

        compose.onNodeWithText(context.getString(R.string.group_member_limit)).assertIsNotEnabled()
    }

    @Test
    fun memberLimitDialogLocalizesOutOfRangeError() {
        compose.setContent {
            GroupMemberLimitDialog(
                currentLimit = null,
                defaultLimit = 50,
                saving = false,
                onDismiss = {},
                onSave = {},
            )
        }

        compose.onNode(hasSetTextAction()).performTextClearance()
        compose.onNode(hasSetTextAction()).performTextInput("1")

        compose.onNodeWithText(context.getString(R.string.group_member_limit_invalid, 2, 50))
            .assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.common_save)).assertIsNotEnabled()
    }

    @Test
    fun dissolveDialogExplainsIrreversibilityAndConfirms() {
        var confirmed = 0
        compose.setContent {
            GroupDissolveConfirmDialog(
                saving = false,
                onDismiss = {},
                onConfirm = { confirmed++ },
            )
        }

        compose.onNodeWithText(context.getString(R.string.group_dissolve_message)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.group_dissolve_confirm_action)).performClick()

        compose.runOnIdle { assertEquals(1, confirmed) }
    }

    @Test
    fun dissolveCompletionEffectTriggersNavigationOnce() {
        var dissolved by mutableStateOf(false)
        var navigations = 0
        compose.setContent {
            GroupDissolveCompletionEffect(dissolved = dissolved, onDissolved = { navigations++ })
        }

        compose.runOnIdle { assertEquals(0, navigations) }
        compose.runOnIdle { dissolved = true }
        compose.waitForIdle()

        assertEquals(1, navigations)
    }
}
