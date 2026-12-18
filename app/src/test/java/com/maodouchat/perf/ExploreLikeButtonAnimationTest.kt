package com.maodouchat.perf

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ui.screen.explore.AnimatedLikeButton
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 发现页点赞按钮的点赞弹簧只允许改绘制。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ExploreLikeButtonAnimationTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun likeSpringDoesNotRecomposeWhileAnimating() {
        compose.mainClock.autoAdvance = false
        var liked by mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                Box(Modifier) {
                    AnimatedLikeButton(likedByMe = liked, onLike = { liked = !liked })
                }
            }
        }
        compose.waitForIdle()
        RecompositionCounter().use { counter ->
            counter.attach(compose)
            counter.reset()
            liked = true
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            counter.reset()
            repeat(30) { compose.mainClock.advanceTimeByFrame() }
            compose.waitForIdle()
            assertEquals(
                "点赞弹簧 30 帧期间不应重组（改前逐帧读 animateFloatAsState）",
                0,
                counter.scopeEnters,
            )
        }
    }
}
