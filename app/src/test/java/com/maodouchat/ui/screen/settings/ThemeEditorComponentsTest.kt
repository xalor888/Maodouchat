package com.maodouchat.ui.screen.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class ThemeEditorComponentsTest {

    @get:Rule
    val compose = createComposeRule()

    private fun str(id: Int): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    @Test
    fun `variant selector exposes radio semantics and 48dp touch targets`() {
        var selected by mutableStateOf(ThemeVariant.LIGHT)
        val hasRadioRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)

        compose.setContent {
            MaterialTheme {
                ThemeVariantSelector(
                    selectedVariant = selected,
                    onSelectVariant = { selected = it },
                )
            }
        }

        val lightNode = compose.onNodeWithText(str(R.string.theme_variant_light), useUnmergedTree = false)
        val darkNode = compose.onNodeWithText(str(R.string.theme_variant_dark), useUnmergedTree = false)

        lightNode.assert(hasRadioRole).assertIsSelected()
        darkNode.assert(hasRadioRole).assertIsNotSelected()

        val lightBounds = lightNode.getUnclippedBoundsInRoot()
        val darkBounds = darkNode.getUnclippedBoundsInRoot()
        assertTrue(lightBounds.right - lightBounds.left >= 48.dp)
        assertTrue(lightBounds.bottom - lightBounds.top >= 48.dp)
        assertTrue(darkBounds.right - darkBounds.left >= 48.dp)
        assertTrue(darkBounds.bottom - darkBounds.top >= 48.dp)

        darkNode.performClick()
        compose.waitForIdle()

        assertEquals(ThemeVariant.DARK, selected)
        darkNode.assertIsSelected()
        lightNode.assertIsNotSelected()
    }

    @Test
    fun `color slot row exposes reset button with accessible target only when customized`() {
        var current by mutableStateOf<Color?>(null)
        var clicks = 0
        var resets = 0

        compose.setContent {
            MaterialTheme {
                ThemeColorSlotRow(
                    name = str(R.string.theme_slot_accent),
                    current = current,
                    previewDefault = Color(0xFF3390EC),
                    onClick = { clicks++ },
                    onReset = { resets++ },
                )
            }
        }

        compose.onNodeWithText(str(R.string.theme_slot_default)).assertIsDisplayed()
        compose.onNodeWithContentDescription(str(R.string.theme_slot_reset)).assertDoesNotExist()

        compose.onNodeWithText(str(R.string.theme_slot_accent)).performClick()
        assertEquals(1, clicks)

        compose.runOnIdle { current = Color(0xFF112233) }
        compose.waitForIdle()

        compose.onNodeWithText("#FF112233").assertIsDisplayed()
        val resetButton = compose.onNodeWithContentDescription(str(R.string.theme_slot_reset))
        resetButton.assertIsDisplayed()
        val resetBounds = resetButton.getUnclippedBoundsInRoot()
        assertTrue(resetBounds.right - resetBounds.left >= 48.dp)
        assertTrue(resetBounds.bottom - resetBounds.top >= 48.dp)

        resetButton.performClick()
        assertEquals(1, resets)
    }

    @Test
    fun `quick presets row swaps light and dark sets and dispatches clicked preset`() {
        var variant by mutableStateOf(ThemeVariant.LIGHT)
        var applied: ThemeQuickPreset? = null

        compose.setContent {
            MaterialTheme {
                ThemeQuickPresetsRow(
                    variant = variant,
                    onApplyPreset = { applied = it },
                )
            }
        }

        val firstLight = LIGHT_QUICK_PRESETS.first()
        compose.onNodeWithText(str(firstLight.nameRes)).assertIsDisplayed().performClick()
        assertEquals(firstLight, applied)

        compose.runOnIdle { variant = ThemeVariant.DARK }
        compose.waitForIdle()

        val firstDark = DARK_QUICK_PRESETS.first()
        compose.onNodeWithText(str(firstDark.nameRes)).assertIsDisplayed().performClick()
        assertEquals(firstDark, applied)
    }
}
