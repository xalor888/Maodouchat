package com.maodouchat.perf

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ui.component.PullToRefreshLayout
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 会话列表下拉刷新指示器的动画只允许改绘制。
 *
 * 场景：`PullToRefreshLayout` 包着会话列表。刷新开始时指示器位移从 0 动画到顶部高度，
 * 改前 `animatedOffset` 在组合体里被 `progress` / `showIndicator` 逐帧读取，
 * 动画每推进一帧都会重组整个外层（含列表 content）；`AnimatedVisibility` 的进出过渡
 * 也会在过渡期间反复重组。改后连续值只在 layout / graphicsLayer 的 lambda 里读，
 * 显示开关用 `snapshotFlow` 折算成普通 state，只在阈值处翻转。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ChatListPullRefreshAnimationTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun refreshIndicatorAnimationDoesNotRecomposeWhileAnimating() {
        compose.mainClock.autoAdvance = false
        var refreshing by mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(360.dp)) {
                    PullToRefreshLayout(
                        isRefreshing = refreshing,
                        onRefresh = { refreshing = true },
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Text("chat list content")
                    }
                }
            }
        }
        compose.waitForIdle()
        RecompositionCounter().use { counter ->
            counter.attach(compose)
            counter.reset()
            refreshing = true
            // 先让「是否显示指示器 / 挂载」的离散状态翻转完成，再进入动画帧窗口。
            repeat(3) { compose.mainClock.advanceTimeByFrame() }
            compose.waitForIdle()
            counter.reset()
            repeat(30) { compose.mainClock.advanceTimeByFrame() }
            compose.waitForIdle()
            assertEquals(
                "下拉刷新指示器动画 30 帧期间不应重组外层（改前逐帧读 animatedOffset）",
                0,
                counter.scopeEnters,
            )
        }
    }
}
