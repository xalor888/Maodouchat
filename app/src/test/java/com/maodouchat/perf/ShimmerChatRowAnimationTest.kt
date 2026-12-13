package com.maodouchat.perf

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ui.component.ShimmerChatRow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 会话列表骨架屏的无限闪烁只允许改绘制。
 *
 * 改前：alpha 在组合体里读（`val alpha by transition.animateFloat(...)` 再 `.background(fill)`），
 * 8 行 x 30 帧 = 1624 个 scope 进入。改后 alpha 只在 `graphicsLayer` 里读，实测 0。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ShimmerChatRowAnimationTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun shimmerDoesNotRecomposeWhileAnimating() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(360.dp)) {
                    repeat(8) { ShimmerChatRow() }
                }
            }
        }
        compose.waitForIdle()
        RecompositionCounter().use { counter ->
            counter.attach(compose)
            counter.reset()
            repeat(30) { compose.mainClock.advanceTimeByFrame() }
            compose.waitForIdle()
            assertEquals("骨架会话行 30 帧不允许重组（改前 1624）", 0, counter.scopeEnters)
        }
    }
}
