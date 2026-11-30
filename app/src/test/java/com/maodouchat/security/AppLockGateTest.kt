package com.maodouchat.security

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.R
import com.maodouchat.ui.screen.lock.AppLockGate
import com.maodouchat.ui.screen.lock.AppLockGateWithRecovery
import androidx.fragment.app.FragmentActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/**
 * The widget configuration activity is exported and reachable without the main
 * task, so it renders its chat picker behind [AppLockGate]. These tests pin the
 * security property: while the app lock is on and the account is not
 * authenticated, the gate shows the lock screen and never composes/loads the
 * chat list content.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AppLockGateTest {

    @get:Rule
    val compose = createComposeRule()

    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun lockedGateDoesNotLoadWidgetConfigChats() {
        var contentComposed = false
        compose.setContent {
            AppLockGate(locked = true) {
                contentComposed = true
            }
        }

        compose.onNodeWithText(context.getString(R.string.lock_subtitle)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.lock_unlock_action)).assertIsDisplayed()
        assertFalse("chat picker must not compose before unlock", contentComposed)
    }

    @Test
    fun unlockedGateComposesContent() {
        compose.setContent {
            AppLockGate(locked = false) {
                Text("widget-config-content")
            }
        }

        compose.onNodeWithText("widget-config-content").assertIsDisplayed()
    }

    @Test
    fun forgotPinRequiresExplicitSecondConfirmation() {
        var recoveryCalls = 0
        var contentComposed = false
        compose.setContent {
            AppLockGate(
                locked = true,
                onForgotPin = { recoveryCalls++ },
            ) {
                contentComposed = true
            }
        }

        assertFalse(contentComposed)
        compose.onNodeWithText(context.getString(R.string.lock_forgot_pin_action)).performClick()
        compose.onNodeWithText(context.getString(R.string.lock_forgot_pin_title)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.lock_forgot_pin_warning)).assertIsDisplayed()

        // Opening the warning is not consent; only the destructive confirmation runs recovery.
        assertEquals(0, recoveryCalls)
        assertFalse(contentComposed)

        compose.onNodeWithText(context.getString(R.string.lock_forgot_pin_confirm)).performClick()
        assertEquals(1, recoveryCalls)
        assertTrue("recovery must not reveal protected content", !contentComposed)
    }

    @Test
    fun failedRecoveryKeepsLockSurfaceAndDoesNotLeave() {
        val activity = Robolectric.buildActivity(FragmentActivity::class.java).setup().get()
        var recovered = 0
        compose.setContent {
            AppLockGateWithRecovery(
                activity = activity,
                onUnlocked = {},
                onRecovered = { recovered++ },
                recovery = { false },
            ) {
                Text("must-not-be-visible")
            }
        }

        compose.onNodeWithText(context.getString(R.string.lock_forgot_pin_action)).performClick()
        compose.onNodeWithText(context.getString(R.string.lock_forgot_pin_confirm)).performClick()
        val failure = context.getString(R.string.lock_forgot_pin_failed)
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText(failure).fetchSemanticsNodes().isNotEmpty()
        }

        assertEquals("failed purge must not leave/recreate the lock surface", 0, recovered)
        compose.onNodeWithText(context.getString(R.string.lock_subtitle)).assertIsDisplayed()
        assertFalse(
            compose.onAllNodesWithText("must-not-be-visible").fetchSemanticsNodes().isNotEmpty()
        )
    }
}
