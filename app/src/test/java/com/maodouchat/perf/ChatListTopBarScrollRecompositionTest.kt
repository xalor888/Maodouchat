package com.maodouchat.perf

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ui.component.CollapsingGlassLargeTopBar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 会话列表顶栏的塌陷进度必须只在绘制层读。
 *
 * 场景：会话列表向下滚动，`CollapsingGlassLargeTopBar` 用
 * `scrollBehavior.state.collapsedFraction` 驱动背景透明度、模糊半径、标题字号和分隔线。
 * 改前这些值在组合体里逐帧读，滚动每一帧都会重组整个顶栏（含标题与 actions）；
 * 实测同一区间内滚动 10px：scopeEnters 11（逐帧重组顶栏）。
 * 改后塌陷进度只在 layout / draw / graphicsLayer 的 lambda 里读，结构开关用
 * `snapshotFlow` 折算成普通 state，只在阈值处翻转一次：scopeEnters 0。
 *
 * 口径：`RecompositionCounter.scopeEnters`，同一塌陷区间内滚动（只改
 * `collapsedFraction` 连续值、不跨结构阈值）必须为 0。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@OptIn(ExperimentalMaterial3Api::class)
class ChatListTopBarScrollRecompositionTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun scrollingWithinCollapseRangeDoesNotRecomposeTopBar() {
        val listState = LazyListState()
        lateinit var scrollBehavior: androidx.compose.material3.TopAppBarScrollBehavior
        compose.setContent {
            MaterialTheme {
                scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .nestedScroll(scrollBehavior.nestedScrollConnection)
                ) {
                    CollapsingGlassLargeTopBar(
                        title = "Chats",
                        scrollBehavior = scrollBehavior,
                    )
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize().weight(1f)) {
                        items((0 until 50).toList()) { index ->
                            Text("row $index")
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        // 模拟 LazyColumn 向上滚动时对 nested scroll 的消费，把顶栏推到部分塌陷区间。
        val connection = scrollBehavior.nestedScrollConnection
        connection.onPreScroll(Offset(0f, -40f), NestedScrollSource.UserInput)
        compose.waitForIdle()
        val fractionBefore = scrollBehavior.state.collapsedFraction
        assertTrue(
            "前置条件失败：塌陷进度应停在中间区间，实际 $fractionBefore",
            fractionBefore > 0.08f && fractionBefore < 0.5f,
        )

        RecompositionCounter().use { counter ->
            counter.attach(compose)
            counter.reset()
            // 同一塌陷区间内再滚一小段，只改变 collapsedFraction 的连续值。
            connection.onPreScroll(Offset(0f, -10f), NestedScrollSource.UserInput)
            compose.waitForIdle()
            val fractionAfter = scrollBehavior.state.collapsedFraction
            assertTrue(
                "前置条件失败：第二次滚动应让塌陷进度前进且不跨阈值，$fractionBefore -> $fractionAfter",
                fractionAfter > fractionBefore && fractionAfter < 0.5f,
            )
            assertEquals(
                "会话列表顶栏在同一塌陷区间内滚动不应重组（改前逐帧读 collapsedFraction）",
                0,
                counter.scopeEnters,
            )
        }
    }

}
