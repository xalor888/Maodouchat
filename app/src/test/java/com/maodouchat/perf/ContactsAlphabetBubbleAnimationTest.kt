package com.maodouchat.perf

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.down
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ui.screen.contacts.AlphabetScroller
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 通讯录右侧 A–Z 索引条的气泡弹簧只允许改绘制。
 *
 * 场景：按住/拖动字母索引条快速滚动通讯录，`AlphabetScroller` 用 `animateFloatAsState`
 * 驱动气泡出现/消失的弹簧。改前 `if (bubbleScale > 0.01f)` 在组合体里逐帧读动画值，
 * 弹簧每推进一帧都会重组整个索引条（含 26 个字母节点）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ContactsAlphabetBubbleAnimationTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun alphabetBubbleSpringDoesNotRecomposeWhileAnimating() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(360.dp).height(400.dp)) {
                    AlphabetScroller(
                        letters = listOf("A", "B", "C"),
                        onLetterClick = {},
                        modifier = Modifier.fillMaxHeight(),
                    )
                }
            }
        }
        compose.waitForIdle()
        // 按住字母触发气泡出现弹簧
        compose.onNodeWithText("A").performTouchInput { down(center) }
        // 先让 activeLetter / bubbleVisible 这些离散状态翻转完成，再进入动画帧窗口。
        repeat(6) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        RecompositionCounter().use { counter ->
            counter.attach(compose)
            counter.reset()
            repeat(30) { compose.mainClock.advanceTimeByFrame() }
            compose.waitForIdle()
            assertEquals(
                "字母索引气泡弹簧 30 帧期间不应重组索引条（改前逐帧读 bubbleScale）",
                0,
                counter.scopeEnters,
            )
        }
    }
}
