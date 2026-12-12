package com.maodouchat.perf

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ui.component.CapsuleTabBar
import com.maodouchat.ui.component.LiquidBottomTabItem
import com.maodouchat.ui.component.NavigationRailBar
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.ui.theme.MotionSettings
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 宽屏导航（NavigationRailBar）与胶囊 tab（CapsuleTabBar）的同款颜色动画回归。
 *
 * 第 7 轮修的是底栏：animateColorAsState 的返回值在组合期被读，补间每推进一帧就重组
 * 一次导航项。这两个组件是同一写法，本轮按同口径量一遍。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RailAndCapsuleTabSwitchTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val tabs = listOf(
        LiquidBottomTabItem(Icons.Filled.ChatBubble, label = "会话"),
        LiquidBottomTabItem(Icons.Filled.Group, label = "联系人"),
        LiquidBottomTabItem(Icons.Filled.Explore, label = "发现"),
        LiquidBottomTabItem(Icons.Filled.Settings, label = "设置"),
    )

    @Test
    fun railTabSwitchStaysUnderCap() {
        var tab by mutableIntStateOf(0)
        compose.setContent {
            CompositionLocalProvider(
                LocalMotionSettings provides MotionSettings(animationsEnabled = true, durationScale = 1f),
            ) {
                MaterialTheme {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Box(modifier = Modifier.fillMaxSize().weight(1f))
                        NavigationRailBar(
                            selectedTab = tab,
                            onTabSelected = { tab = it },
                            expanded = true,
                            tabs = tabs,
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        val reading = measure { tab = 1 }
        println("RAIL_SWITCH ${reading.describe()}")
        RenderReport.record("rail_tab_switch", reading.enters, "scope_enters", "jvm-robolectric", "0->1, animations on")
        assertTrue("宽屏导航切 tab 的 scope 进入（${reading.enters}）超出上限 $RAIL_CAP", reading.enters <= RAIL_CAP)
    }

    @Test
    fun capsuleTabSwitchStaysUnderCap() {
        var tab by mutableIntStateOf(0)
        compose.setContent {
            CompositionLocalProvider(
                LocalMotionSettings provides MotionSettings(animationsEnabled = true, durationScale = 1f),
            ) {
                MaterialTheme {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Box(modifier = Modifier.fillMaxSize().weight(1f))
                        CapsuleTabBar(
                            tabs = listOf("全部", "未读", "群组", "收藏"),
                            selectedTabIndex = tab,
                            onTabSelected = { tab = it },
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        val reading = measure { tab = 1 }
        println("CAPSULE_SWITCH ${reading.describe()}")
        RenderReport.record("capsule_tab_switch", reading.enters, "scope_enters", "jvm-robolectric", "0->1, animations on")
        assertTrue("胶囊 tab 切换的 scope 进入（${reading.enters}）超出上限 $CAPSULE_CAP", reading.enters <= CAPSULE_CAP)
    }

    private fun measure(block: () -> Unit): Reading {
        RecompositionCounter().use { counter ->
            counter.attach(compose)
            counter.reset()
            block()
            compose.waitForIdle()
            return Reading(counter.scopeEnters, counter.invalidations, counter.compositions)
        }
    }

    private data class Reading(val enters: Int, val invalidations: Int, val compositions: Int) {
        fun describe(): String = "enters=$enters invalidations=$invalidations compositions=$compositions"
    }

    private companion object {
        /** 改前 294（颜色补间逐帧读）；瞬切后实测 18。 */
        const val RAIL_CAP = 18

        /** 改前 92；瞬切后实测 12（滑块位移补间只进布局，不进组合）。 */
        const val CAPSULE_CAP = 12
    }
}
