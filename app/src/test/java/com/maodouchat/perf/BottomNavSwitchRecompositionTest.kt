package com.maodouchat.perf

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ui.screen.chatlist.BottomNavBar
import com.maodouchat.ui.theme.LocalLiquidGlassEnabled
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.ui.theme.MotionSettings
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 切 tab 的重组上限：**选中色动画不允许在组合期逐帧读值**。
 *
 * 第 7 轮基线测到只切底栏（内容页为空）就有 126 次 scope 进入 / 8 次组合，
 * 根因是 `animateColorAsState` 的返回值在组合体里读（图标 tint、标签 color），
 * 弹簧每推进一帧就重组一次导航项。Telegram 的底栏选中色是瞬切，没有这个代价。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class BottomNavSwitchRecompositionTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun pinnedBottomNavSwitchStaysUnderCap() {
        val reading = switchCost(glass = false)
        println("NAV_SWITCH pinned: ${reading.describe()}")
        assertTrue(
            "贴底底栏切 tab 的 scope 进入（${reading.enters}）超出上限 $NAV_SWITCH_ENTER_CAP",
            reading.enters <= NAV_SWITCH_ENTER_CAP,
        )
    }

    @Test
    fun liquidBottomNavFallbackSwitchStaysUnderCap() {
        val reading = switchCost(glass = true)
        println("NAV_SWITCH liquid-fallback: ${reading.describe()}")
        assertTrue(
            "玻璃底栏（无 backdrop 兜底路径）切 tab 的 scope 进入（${reading.enters}）超出上限 $NAV_SWITCH_ENTER_CAP",
            reading.enters <= NAV_SWITCH_ENTER_CAP,
        )
    }

    private fun switchCost(glass: Boolean): Reading {
        var tab by mutableIntStateOf(0)
        compose.setContent {
            CompositionLocalProvider(
                LocalLiquidGlassEnabled provides glass,
                LocalMotionSettings provides MotionSettings(animationsEnabled = true, durationScale = 1f),
            ) {
                MaterialTheme {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Box(modifier = Modifier.fillMaxSize().weight(1f))
                        BottomNavBar(selectedTab = tab, onTabSelected = { tab = it })
                    }
                }
            }
        }
        compose.waitForIdle()

        RecompositionCounter().use { counter ->
            counter.attach(compose)
            counter.reset()
            tab = 1
            compose.waitForIdle()
            return Reading(counter.scopeEnters, counter.invalidations, counter.compositions)
        }
    }

    private data class Reading(val enters: Int, val invalidations: Int, val compositions: Int) {
        fun describe(): String = "enters=$enters invalidations=$invalidations compositions=$compositions"
    }

    private companion object {
        const val NAV_SWITCH_ENTER_CAP = 22
    }
}
