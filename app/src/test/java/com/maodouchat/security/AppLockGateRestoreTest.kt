package com.maodouchat.security

import android.os.Bundle
import android.os.Looper
import androidx.activity.compose.setContent
import androidx.biometric.BiometricPrompt
import androidx.biometric.internal.BiometricViewModel
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.R
import com.maodouchat.ui.screen.lock.AppLockGate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * Process-death restore must never turn a previously-unlocked composable into
 * an authentication bypass. These hosts reproduce the two production shapes:
 * the main task removes the gate after unlock, while the exported widget
 * configuration activity keeps it composed with `locked=false`.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AppLockGateRestoreTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun mainTaskRestoreKeepsLockAfterGateLeavesComposition() {
        val first = Robolectric.buildActivity(MainTaskGateHostActivity::class.java).setup()
        assertLockVisible()

        unlockThroughBiometric(first.get())
        compose.onNodeWithText(CONTENT).assertIsDisplayed()
        compose.waitForIdle()

        val savedState = Bundle()
        first.saveInstanceState(savedState).pause().stop().destroy()
        Robolectric.buildActivity(MainTaskGateHostActivity::class.java)
            .create(savedState)
            .start()
            .resume()
            .visible()

        compose.waitForIdle()
        println("MAIN_RESTORED_CONTENT=${contentCount()}")
        assertLockVisible()
        assertEquals(0, contentCount())
    }

    @Test
    fun widgetConfigRestoreKeepsLockWhenGateStaysComposed() {
        val first = Robolectric.buildActivity(WidgetConfigGateHostActivity::class.java).setup()
        assertLockVisible()

        unlockThroughBiometric(first.get())
        compose.onNodeWithText(CONTENT).assertIsDisplayed()
        compose.waitForIdle()

        val savedState = Bundle()
        first.saveInstanceState(savedState).pause().stop().destroy()
        Robolectric.buildActivity(WidgetConfigGateHostActivity::class.java)
            .create(savedState)
            .start()
            .resume()
            .visible()

        compose.waitForIdle()
        println("WIDGET_RESTORED_CONTENT=${contentCount()}")
        assertLockVisible()
        assertEquals(0, contentCount())
    }

    private fun assertLockVisible() {
        compose.onNodeWithText(context.getString(R.string.lock_subtitle)).assertIsDisplayed()
    }

    private fun contentCount(): Int =
        compose.onAllNodesWithText(CONTENT).fetchSemanticsNodes().size

    private fun unlockThroughBiometric(activity: FragmentActivity) {
        compose.waitUntil(10_000) {
            activity.supportFragmentManager.fragments.isNotEmpty()
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        val viewModel = ViewModelProvider(activity)[BiometricViewModel::class.java]
        val resultField = BiometricViewModel::class.java
            .getDeclaredField("mAuthenticationResult")
            .apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val result = resultField.get(viewModel)
            as MutableLiveData<BiometricPrompt.AuthenticationResult>
        val resultConstructor = BiometricPrompt.AuthenticationResult::class.java
            .getDeclaredConstructor(
                BiometricPrompt.CryptoObject::class.java,
                Int::class.javaPrimitiveType,
            )
            .apply { isAccessible = true }
        result.postValue(
            resultConstructor.newInstance(
                null,
                BiometricPrompt.AUTHENTICATION_RESULT_TYPE_BIOMETRIC,
            )
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(CONTENT).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private companion object {
        const val CONTENT = "app-content"
    }
}

/** Mirrors MainActivity: the whole gate leaves composition after unlock. */
class MainTaskGateHostActivity : FragmentActivity() {
    private var showAppLock by mutableStateOf(true)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            if (showAppLock) {
                AppLockGate(locked = true, onUnlocked = { showAppLock = false }) {
                    Text("app-content")
                }
            } else {
                Text("app-content")
            }
        }
    }
}

/** Mirrors ConversationWidgetConfigActivity: the gate stays composed after unlock. */
class WidgetConfigGateHostActivity : FragmentActivity() {
    private var locked by mutableStateOf(true)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AppLockGate(locked = locked, onUnlocked = { locked = false }) {
                Text("app-content")
            }
        }
    }
}
