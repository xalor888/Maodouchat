package com.maodouchat.perf

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.down
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.moveBy
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.up
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ui.component.SwipeableChatItem
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 会话行滑开/收起的弹簧动画只允许改绘制。
 *
 * 场景：会话行右滑后松手，`SwipeableChatItem` 用 `Animatable<Float>` 跑弹簧。
 * 改前 `offset.value` 在组合体里被 `if (offset.value < 0f)` / `progress` 逐帧读取，
 * 弹簧每推进一帧都会重组整行（含 `content()` 里的 ChatListItem）：30 帧 191 个 scope。
 * 改后连续偏移只在 layout / graphicsLayer / drawBehind 的 lambda 里读，动作层显隐
 * 折算成普通 state，只在跨 0 阈值时翻转一次。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ChatListSwipeSettleAnimationTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun swipeSettleSpringDoesNotRecomposeRowPerFrame() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize().testTag("row")) {
                    SwipeableChatItem(
                        modifier = Modifier.fillMaxSize(),
                        isPinned = false,
                    ) {
                        Text("chat row content")
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        // 短拖后松手：触发 settle/close 弹簧。
        compose.onNodeWithTag("row").performTouchInput {
            down(center)
            advanceEventTime(16)
            moveBy(Offset(90f, 0f))
            advanceEventTime(16)
            moveBy(Offset(90f, 0f))
            advanceEventTime(16)
            up()
        }
        compose.mainClock.advanceTimeByFrame()
        RecompositionCounter().use { counter ->
            counter.attach(compose)
            counter.reset()
            repeat(30) { compose.mainClock.advanceTimeBy(16) }
            compose.waitForIdle()
            assertTrue(
                "会话行滑动弹簧 30 帧只允许跨 0 阈值收起动作层的那一次结构重组" +
                    "（改前逐帧 191），实际 ${counter.scopeEnters}",
                counter.scopeEnters <= 20,
            )
        }
    }
}
