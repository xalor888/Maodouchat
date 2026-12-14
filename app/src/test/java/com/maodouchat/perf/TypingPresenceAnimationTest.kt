package com.maodouchat.perf

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ui.component.TypingPresence
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 聊天页「对方正在输入」气泡的三点动画只允许改绘制。
 * 改前 30 帧 = 145 个 scope 进入；改后 0。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class TypingPresenceAnimationTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun typingDotsDoNotRecomposeWhileAnimating() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme { TypingPresence(visible = true) }
        }
        compose.waitForIdle()
        RecompositionCounter().use { counter ->
            counter.attach(compose)
            counter.reset()
            repeat(30) { compose.mainClock.advanceTimeByFrame() }
            compose.waitForIdle()
            assertEquals("输入中气泡 30 帧不允许重组（改前 145）", 0, counter.scopeEnters)
        }
    }
}
