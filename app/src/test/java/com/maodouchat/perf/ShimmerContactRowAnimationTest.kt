package com.maodouchat.perf

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ui.component.ShimmerContactRow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 通讯录骨架屏的无限闪烁只允许改绘制。
 * 改前 10 行 x 30 帧 = 1450 个 scope 进入；改后 0。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ShimmerContactRowAnimationTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun shimmerDoesNotRecomposeWhileAnimating() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(360.dp)) {
                    repeat(10) { ShimmerContactRow() }
                }
            }
        }
        compose.waitForIdle()
        RecompositionCounter().use { counter ->
            counter.attach(compose)
            counter.reset()
            repeat(30) { compose.mainClock.advanceTimeByFrame() }
            compose.waitForIdle()
            assertEquals("骨架联系人行 30 帧不允许重组（改前 1450）", 0, counter.scopeEnters)
        }
    }
}
