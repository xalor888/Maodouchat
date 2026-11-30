package com.maodouchat.ui.layout

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 双栏状态（`ui/layout/AdaptiveLayout.kt`）的回归测试。
 *
 * 曾经的缺陷：`listPaneFraction` 是构造时冻结的 `val`，拖拽分隔条虽然把新比例
 * 写进了 SharedPreferences，但双栏宽度读到的是旧值——**分隔条拖不动**。
 * 这里钉死「比例必须跟着拖拽实时变」。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AdaptiveLayoutStateTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `list pane fraction follows the drag instead of freezing at construction`() {
        lateinit var state: AdaptiveLayoutState
        compose.setContent {
            state = rememberAdaptiveLayoutState(isTwoPane = true)
        }
        val initial = state.listPaneFraction
        compose.runOnIdle { state.onListPaneFractionChange(0.45f) }
        compose.runOnIdle {
            assertEquals(0.45f, state.listPaneFraction, 0.0001f)
            assertNotEquals(initial, state.listPaneFraction)
        }
    }

    @Test
    fun `fraction is clamped into the allowed range`() {
        lateinit var state: AdaptiveLayoutState
        compose.setContent {
            state = rememberAdaptiveLayoutState(isTwoPane = true)
        }
        compose.runOnIdle { state.onListPaneFractionChange(0.99f) }
        compose.runOnIdle {
            assertEquals(
                AdaptiveLayoutConstants.MAX_LIST_FRACTION,
                state.listPaneFraction,
                0.0001f,
            )
        }
        compose.runOnIdle { state.onListPaneFractionChange(0.01f) }
        compose.runOnIdle {
            assertEquals(
                AdaptiveLayoutConstants.MIN_LIST_FRACTION,
                state.listPaneFraction,
                0.0001f,
            )
        }
    }

    @Test
    fun `reset restores the default fraction`() {
        lateinit var state: AdaptiveLayoutState
        compose.setContent {
            state = rememberAdaptiveLayoutState(isTwoPane = true)
        }
        compose.runOnIdle { state.onListPaneFractionChange(0.45f) }
        compose.runOnIdle { state.onResetFraction() }
        compose.runOnIdle {
            assertEquals(
                AdaptiveLayoutConstants.DEFAULT_LIST_FRACTION,
                state.listPaneFraction,
                0.0001f,
            )
        }
    }

    @Test
    fun `two pane flag follows the caller`() {
        lateinit var state: AdaptiveLayoutState
        compose.setContent {
            state = rememberAdaptiveLayoutState(isTwoPane = false)
        }
        compose.runOnIdle {
            assertEquals(false, state.isTwoPane)
        }
    }

    @Test
    fun `dragging the divider moves the pane by the dragged share of the row`() {
        // 缺陷：拖拽换算拿**分隔条自己**的宽度（4dp）当分母，
        // 于是拖 1px 就等于整行宽度的一部分，左栏直接被夹到边界（拖不动）。
        // 正确口径：位移占**整行宽度**的比例。
        val rowWidth = 2000
        val afterTenPercent = fractionAfterDrag(
            currentFraction = 0.32f,
            dragPx = rowWidth * 0.10f,
            rowWidthPx = rowWidth,
        )
        assertEquals(0.42f, afterTenPercent, 0.001f)

        val afterTinyDrag = fractionAfterDrag(
            currentFraction = 0.32f,
            dragPx = 4f,
            rowWidthPx = rowWidth,
        )
        assertEquals(0.322f, afterTinyDrag, 0.0001f)
    }

    @Test
    fun `dragging the divider is clamped into the allowed range`() {
        val rowWidth = 1000
        assertEquals(
            AdaptiveLayoutConstants.MAX_LIST_FRACTION,
            fractionAfterDrag(0.4f, 900f, rowWidth),
            0.0001f,
        )
        assertEquals(
            AdaptiveLayoutConstants.MIN_LIST_FRACTION,
            fractionAfterDrag(0.4f, -900f, rowWidth),
            0.0001f,
        )
    }

    @Test
    fun `dragging with an unmeasured row keeps the fraction`() {
        assertEquals(0.32f, fractionAfterDrag(0.32f, 40f, 0), 0.0001f)
    }
}
