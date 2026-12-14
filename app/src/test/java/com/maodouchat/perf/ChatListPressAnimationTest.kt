package com.maodouchat.perf

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.down
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.up
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Chat
import com.maodouchat.ui.screen.chatlist.ChatListItem
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 会话行按压反馈的回归门禁。
 *
 * `ChatListItem` 的按压缩放写成 `animateFloatAsState` 后，如果在组合体里读值
 * （`val scale by ...` 再拼进 Modifier），按压弹簧的每一帧都会让整行重新组合。
 * 正确写法是把 `State` 直接交给 `graphicsLayer { }`：动画帧只更新 layer，不进组合。
 *
 * 口径：按住/松手稳定后，弹簧期间的 scope 进入数必须 <= 1（只允许 pressed 状态本身
 * 那一次重组）；改前分别是 6 / 12（30 帧窗口，实测见 docs/perf-baseline-2026-12-14.md）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ChatListPressAnimationTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val chat = Chat(
        id = "chat-press",
        lastMessage = "按压动画期间不应反复重组整行",
        lastMessageTime = 1_700_000_000_000L,
        unreadCount = 1,
    )

    private fun setContent() {
        compose.setContent {
            MaterialTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    Box(modifier = Modifier.width(360.dp).testTag(ROW_TAG)) {
                        ChatListItem(chat = chat, onClick = {})
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun pressHoldSpringDoesNotRecomposeTheRowPerFrame() {
        setContent()
        val row = compose.onNodeWithTag(ROW_TAG)
        RecompositionCounter().use { counter ->
            counter.attach(compose)
            row.performTouchInput { down(center) }
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            counter.reset()

            repeat(30) { compose.mainClock.advanceTimeByFrame() }
            compose.waitForIdle()

            assertTrue(
                "按住 30 帧期间 session 行重组了 ${counter.scopeEnters} 个 scope" +
                    "（只允许 pressed 状态本身的一次重组）",
                counter.scopeEnters <= 1,
            )
        }
    }

    @Test
    fun releaseSpringDoesNotRecomposeTheRowPerFrame() {
        setContent()
        val row = compose.onNodeWithTag(ROW_TAG)
        RecompositionCounter().use { counter ->
            counter.attach(compose)
            row.performTouchInput { down(center) }
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            row.performTouchInput { up() }
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            counter.reset()

            repeat(30) { compose.mainClock.advanceTimeByFrame() }
            compose.waitForIdle()

            assertTrue(
                "松手 30 帧期间 session 行重组了 ${counter.scopeEnters} 个 scope" +
                    "（只允许 pressed 状态本身的一次重组）",
                counter.scopeEnters <= 1,
            )
        }
    }

    private companion object {
        const val ROW_TAG = "pressRow"
    }
}
