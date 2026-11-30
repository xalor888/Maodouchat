package com.maodouchat.security

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.R
import com.maodouchat.ui.screen.lock.AppLockGate
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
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
}
