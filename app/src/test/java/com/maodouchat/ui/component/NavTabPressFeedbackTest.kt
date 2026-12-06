package com.maodouchat.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.ui.theme.MotionSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 按压反馈回归：底部导航 / 侧边导航的 tab 原来是 `indication = null` 且没有任何
 * 其它按压态——手指按下去界面完全不变，这就是「按下去没反应」。
 *
 * 修法：按压缩放到 0.94（与 M3 状态层同量级），松手回弹；动画关闭时直接吸附。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class NavTabPressFeedbackTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun bottomNavTabShrinksWhilePressed() {
        val item = BottomNavItem(
            label = "Chats",
            icon = Icons.Outlined.ChatBubbleOutline,
            selectedIcon = Icons.Outlined.ChatBubbleOutline,
        )
        compose.setContent {
            MaterialTheme {
                Box(Modifier.size(360.dp, 64.dp)) {
                    AnimatedBottomNav(
                        items = listOf(item, item.copy(label = "Explore")),
                        selectedIndex = 0,
                        onItemSelected = {},
                    )
                }
            }
        }

        val before = pressScale(compose)
        compose.onNodeWithContentDescription("Chats").performTouchInput { down(center) }
        compose.waitForIdle()
        val pressed = pressScale(compose)

        assertTrue("按下时 tab 必须缩小（改前 indication=null 且无缩放）：$before -> $pressed", pressed < before)
    }

    @Test
    fun bottomNavTabRestoresAfterRelease() {
        val item = BottomNavItem(
            label = "Chats",
            icon = Icons.Outlined.ChatBubbleOutline,
            selectedIcon = Icons.Outlined.ChatBubbleOutline,
        )
        compose.setContent {
            MaterialTheme {
                Box(Modifier.size(360.dp, 64.dp)) {
                    AnimatedBottomNav(
                        items = listOf(item, item.copy(label = "Explore")),
                        selectedIndex = 0,
                        onItemSelected = {},
                    )
                }
            }
        }

        val before = pressScale(compose)
        compose.onNodeWithContentDescription("Chats").performTouchInput {
            down(center)
            up()
        }
        compose.waitForIdle()

        assertEquals("松手后必须回弹到原尺寸", before, pressScale(compose), 0.01f)
    }

    @Test
    fun pressFeedbackIsSnappedWhenAnimationsDisabled() {
        val item = BottomNavItem(
            label = "Chats",
            icon = Icons.Outlined.ChatBubbleOutline,
            selectedIcon = Icons.Outlined.ChatBubbleOutline,
        )
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                LocalMotionSettings provides MotionSettings(animationsEnabled = false, durationScale = 1f)
            ) {
                MaterialTheme {
                    Box(Modifier.size(360.dp, 64.dp)) {
                        AnimatedBottomNav(
                            items = listOf(item, item.copy(label = "Explore")),
                            selectedIndex = 0,
                            onItemSelected = {},
                        )
                    }
                }
            }
        }

        val before = pressScale(compose)
        compose.onNodeWithContentDescription("Chats").performTouchInput { down(Offset(center.x, center.y)) }
        compose.waitForIdle()
        val pressed = pressScale(compose)

        assertEquals("动画关闭时按压必须立刻到位（无过渡帧）", before * NavTabPressFeedback.PRESSED_SCALE, pressed, 0.001f)
    }

    @Test
    fun railTabShrinksWhilePressed() {
        val tab = LiquidBottomTabItem(
            icon = Icons.Outlined.ChatBubbleOutline,
            selectedIcon = Icons.Outlined.ChatBubbleOutline,
            label = "Chats",
        )
        compose.setContent {
            MaterialTheme {
                Box(Modifier.size(96.dp, 480.dp)) {
                    NavigationRailBar(
                        selectedTab = 0,
                        onTabSelected = {},
                        expanded = false,
                        tabs = listOf(tab, tab.copy(label = "Explore")),
                    )
                }
            }
        }

        val before = pressScale(compose)
        compose.onNodeWithContentDescription("Chats").performTouchInput { down(center) }
        compose.waitForIdle()
        val pressed = pressScale(compose)

        assertTrue("侧边导航按下时也必须缩小：$before -> $pressed", pressed < before)
    }

    private fun pressScale(
        rule: androidx.compose.ui.test.junit4.ComposeContentTestRule,
        label: String = "Chats",
    ): Float = rule.onNode(
        SemanticsMatcher.keyIsDefined(NavTabPressFeedback.Scale) and
            SemanticsMatcher.expectValue(
                androidx.compose.ui.semantics.SemanticsProperties.ContentDescription,
                listOf(label),
            )
    ).fetchSemanticsNode().config[NavTabPressFeedback.Scale]
}
