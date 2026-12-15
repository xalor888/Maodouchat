package com.maodouchat.perf

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ui.component.ShimmerPostCard
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 发现页加载骨架（`ShimmerPostCard`）的无限闪烁只允许改绘制。
 *
 * 场景：`ExploreFeedScreen` 首屏加载分支组合 2 张 `ShimmerPostCard`，每张含 8 个
 * `ShimmerBox`。改前 `val alpha by transition.animateFloat(...)` 在组合体里读，
 * 再 `.background(baseColor.copy(alpha = alpha))`，每帧重组每个占位块。
 * 改后 alpha 只在 `graphicsLayer` 里读，动画帧只更新 layer。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ExploreFeedShimmerAnimationTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun shimmerPostCardsDoNotRecomposeWhileAnimating() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(360.dp)) {
                    repeat(2) { ShimmerPostCard() }
                }
            }
        }
        compose.waitForIdle()
        RecompositionCounter().use { counter ->
            counter.attach(compose)
            counter.reset()
            repeat(30) { compose.mainClock.advanceTimeByFrame() }
            compose.waitForIdle()
            assertEquals(
                "发现页骨架 2 张卡 30 帧不允许重组（改前逐帧读 alpha）",
                0,
                counter.scopeEnters,
            )
        }
    }
}
