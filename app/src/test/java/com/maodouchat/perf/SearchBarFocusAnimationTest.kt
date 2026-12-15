package com.maodouchat.perf

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ui.component.SearchBar
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 通讯录/发现页搜索框的焦点色与清空按钮动画只允许改绘制。
 *
 * 场景：点开搜索框（焦点色过渡）。
 * 改前 `borderColor` / `iconColor` 两个 `animateColorAsState` 在组合体里读，
 * 过渡期间每帧重组整条搜索框（30 帧实测 59）。
 * 改后边框色与图标色只在 draw 阶段读，过渡期间只重画不重组。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class SearchBarFocusAnimationTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun focusColorTransitionDoesNotRecompose() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(360.dp)) {
                    SearchBar(
                        value = "",
                        onValueChange = {},
                        modifier = Modifier.testTag("searchBar"),
                    )
                }
            }
        }
        compose.waitForIdle()
        RecompositionCounter().use { counter ->
            counter.attach(compose)
            counter.reset()
            compose.onNodeWithTag("searchBar").performClick()
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            counter.reset()
            repeat(30) { compose.mainClock.advanceTimeByFrame() }
            compose.waitForIdle()
            assertEquals(
                "搜索框焦点色过渡 30 帧期间不应重组（改前逐帧读 animateColorAsState）",
                0,
                counter.scopeEnters,
            )
        }
    }

}
