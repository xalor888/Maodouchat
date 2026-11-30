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
}
