package com.maodouchat.ui.screen.settings

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class SettingsSectionLabelTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val density by lazy { compose.activity.resources.displayMetrics.density }

    @Test
    fun sectionLabelMeetsFortyDpMinHeightAt1_3xFontScale() {
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(
                    density = LocalDensity.current.density,
                    fontScale = 1.3f,
                )
            ) {
                MaterialTheme {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        SettingsSectionLabel(text = "账号与安全")
                    }
                }
            }
        }
        compose.onNodeWithText("账号与安全").assertIsDisplayed()

        val content = compose.activity.findViewById<android.view.View>(android.R.id.content)
        val labelHeight = content.height
        assertTrue(
            "字体缩放 1.3x 时分组标题文本必须完整显示",
            labelHeight > 0 && labelHeight >= 40 * density,
        )
    }
}
