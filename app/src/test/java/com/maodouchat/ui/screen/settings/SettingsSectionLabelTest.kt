package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SettingsSectionLabelTest {
    @get:Rule
    val compose = createComposeRule()

    private val SECTION_LABEL_TAG = "label-under-test"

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
                        SettingsSectionLabel(
                            text = "账号与安全",
                            modifier = Modifier.testTag(SECTION_LABEL_TAG),
                        )
                    }
                }
            }
        }
        val bounds = compose.onNodeWithTag(SECTION_LABEL_TAG)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "分组标题实际高度 ${bounds.height}px 必须至少 40dp",
            bounds.height >= 40.dp,
        )
        compose.onNodeWithTag(SECTION_LABEL_TAG).assertIsDisplayed()
    }
}
