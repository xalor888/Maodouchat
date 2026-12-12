package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.RecomposeScope
import androidx.compose.runtime.currentRecomposeScope
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.perf.RecompositionCounter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 聊天详情的两个滚动派生信号（`isNearBottom` / `shouldLoadOlderMessages`）不能是
 * 「组合体里读的 `derivedStateOf`」。
 *
 * 背景：本仓 compose-runtime 1.11.1 的 `derivedStateOf` 在组合体里读时，依赖每写一次就
 * 让读它的 scope 失效一次（显式 equality policy 也无效，见 docs/render-performance.md §6.1）。
 * `isNearBottom` 的依赖是 `firstVisibleItemIndex`，滚动每跨一行都会写一次；即使布尔值
 * 一直是 `false` 不变，读它的 FAB 分支也会重跑。正确做法是 `snapshotFlow` + 普通 state，
 * 值不变不写、不重组。
 *
 * 口径：在 index 5 起步，连续滚到 6/7/8（`isNearBottom` 恒为 false，`shouldLoadOlderMessages`
 * 恒为 false），只统计探针 scope 的进入次数。改前应为 3（每次 index 变化一次），改后为 0。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChatDetailScrollSignalRecompositionTest {

    @get:Rule
    val compose = createComposeRule()

    /** 两个探针的 scope，用于只统计它们自己的重组（排除 LazyColumn 新行组合的噪声）。 */
    private val probeScopes = mutableSetOf<RecomposeScope>()
    private val controlScopes = mutableSetOf<RecomposeScope>()

    /**
     * 对照组：旧写法（组合体里读 `derivedStateOf`）的等价副本。
     *
     * 它证明这套量法有分辨力——同样的滚动、同样的作用域过滤，旧写法必须 > 0。
     * 没有这个对照，生产代码读数为 0 也可能只是计数器失灵。
     */
    @Composable
    private fun DerivedControlProbe(listState: LazyListState) {
        controlScopes += currentRecomposeScope
        val near by remember { derivedStateOf { listState.firstVisibleItemIndex <= 1 } }
        Text(text = if (near) "near" else "far")
    }

    /** 只读 isNearBottom 的探针：与 `ChatDetailTimelineSection` 里 FAB 的读法一致。 */
    @Composable
    private fun NearbyBottomProbe(scroll: ChatDetailScrollState) {
        probeScopes += currentRecomposeScope
        Text(text = if (scroll.isNearBottom) "near" else "far")
    }

    /** 只读 shouldLoadOlderMessages 的探针：与 `ChatDetailScrollEffects` 的读法一致。 */
    @Composable
    private fun LoadOlderProbe(scroll: ChatDetailScrollState) {
        probeScopes += currentRecomposeScope
        Text(text = if (scroll.shouldLoadOlderMessages) "load" else "idle")
    }

    private fun setTimeline(listState: LazyListState) {
        compose.setContent {
            val scroll = rememberChatDetailScrollState(listState)
            LaunchedEffect(scroll) { scroll.observeScrollSignals() }
            Column(modifier = Modifier.fillMaxSize()) {
                NearbyBottomProbe(scroll)
                LoadOlderProbe(scroll)
                DerivedControlProbe(listState)
                LazyColumn(state = listState, modifier = Modifier.height(400.dp)) {
                    items((0 until 50).toList()) { index ->
                        Text(text = "row-$index", modifier = Modifier.height(48.dp))
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun scrollingWithoutSignalFlipDoesNotRecomposeReaders() {
        val listState = LazyListState(firstVisibleItemIndex = 5)
        setTimeline(listState)
        RecompositionCounter().use { counter ->
            counter.attach(compose)
            counter.scopeFilter = { it in probeScopes }
            counter.reset()
            runBlocking {
                listState.scrollToItem(6)
                listState.scrollToItem(7)
                listState.scrollToItem(8)
            }
            compose.waitForIdle()
            assertEquals(
                "滚动 3 行但 isNearBottom/shouldLoadOlderMessages 都没翻转，探针 scope 不该重新进入",
                0,
                counter.scopeEnters,
            )
        }
    }

    @Test
    fun flipsAtTheBoundaryStillNotifyReaders() {
        // 反向保证：真的越过边界（index 0/1 ↔ 2）时必须重组，信号不能是死的。
        val listState = LazyListState(firstVisibleItemIndex = 5)
        setTimeline(listState)
        RecompositionCounter().use { counter ->
            counter.attach(compose)
            counter.scopeFilter = { it in probeScopes }
            counter.reset()
            runBlocking { listState.scrollToItem(1) }
            compose.waitForIdle()
            assertEquals("滚回底部附近时 FAB 分支必须重组", true, probeNear(listState))
            assertEquals("信号翻转必须让探针 scope 重新进入", true, counter.scopeEnters > 0)
        }
    }

    @Test
    fun controlDerivedStateStillRecomposesEveryIndexChange() {
        // 对照组：同样的滚动，旧写法（组合体里读 derivedStateOf）每次都失效。
        // 这条用例保证上面那条 0 不是计数器失灵。
        val listState = LazyListState(firstVisibleItemIndex = 5)
        setTimeline(listState)
        RecompositionCounter().use { counter ->
            counter.attach(compose)
            counter.scopeFilter = { it in controlScopes }
            counter.reset()
            runBlocking {
                listState.scrollToItem(6)
                listState.scrollToItem(7)
                listState.scrollToItem(8)
            }
            compose.waitForIdle()
            assertEquals(
                "对照组必须被标脏：derivedStateOf 在组合体里读，index 变了就失效（即使布尔值没变）",
                true,
                counter.invalidations > 0,
            )
        }
    }

    /** 从真实列表状态重算一次，供边界用例断言信号确实翻转。 */
    private fun probeNear(listState: LazyListState): Boolean =
        ChatDetailScrollState(listState).isNearBottom
}
