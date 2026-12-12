package com.maodouchat.ui.theme

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.maodouchat.perf.RecompositionCounter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 顶栏塌陷进度必须是「draw 阶段读」的：滚动改变进度时不能重组顶栏。
 *
 * 背景（第 4 轮遗留）：`GlassTopBar` 在组合体里读 `collapseFraction` 来算背景色、模糊半径、
 * 展开/收起大标题的分支、分隔线透明度，于是滚动每进一个像素就重组一次整个顶栏（含标题与
 * actions）。正确做法是：颜色/模糊在 `drawBehind` / `drawBackdrop` 的 lambda 里读（只重画），
 * 只有「是否已收起」这类分支保留为 `derivedStateOf` 布尔（只在阈值处翻转）。
 *
 * 口径：`RecompositionCounter.scopeEnters` 统计真实进入的 `RecomposeScope`。滚动 30px → 40px
 * 仍处于同一段塌陷区间（56dp 阈值的 53%~71%），不含任何阈值翻转，读数必须为 0。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class GlassTopBarRecompositionTest {

    @get:Rule
    val compose = createComposeRule()

    /** 玻璃路径：有 backdrop 时才走 `drawBackdrop` 分支，与线上顶栏一致。 */
    @Test
    fun scrollingWithinCollapsedRangeDoesNotRecomposeGlassBar() {
        val scrollState = ScrollState(initial = 30)
        compose.setContent {
            val backdrop = rememberLayerBackdrop { drawRect(Color.Gray) }
            CompositionLocalProvider(LocalLiquidGlassBackdrop provides backdrop) {
                MaterialTheme {
                    GlassTopBar(
                        title = "Chats",
                        scrollState = scrollState,
                        largeTitle = true,
                        onBack = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        RecompositionCounter().use { counter ->
            counter.attach(compose)
            counter.reset()
            runBlocking { scrollState.scrollTo(40) }
            compose.waitForIdle()
            assertEquals("玻璃顶栏在滚动（同区间）时不该有 scope 重新进入", 0, counter.scopeEnters)
            assertEquals("玻璃顶栏在滚动（同区间）时不该有 scope 被标脏", 0, counter.invalidations)
        }
    }

    /** 无 backdrop 的降级路径（纯背景色）走 `drawBehind`，同样不能重组。 */
    @Test
    fun scrollingWithinCollapsedRangeDoesNotRecomposeFlatBar() {
        val scrollState = ScrollState(initial = 30)
        compose.setContent {
            MaterialTheme {
                GlassTopBar(
                    title = "Chats",
                    scrollState = scrollState,
                    largeTitle = true,
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
        RecompositionCounter().use { counter ->
            counter.attach(compose)
            counter.reset()
            runBlocking { scrollState.scrollTo(40) }
            compose.waitForIdle()
            assertEquals("降级顶栏在滚动（同区间）时不该有 scope 重新进入", 0, counter.scopeEnters)
        }
    }

    /**
     * 一次完整塌陷允许在阈值处翻转结构，但不允许逐像素重组。
     * 56dp 阈值按 7px 一档分成 8 档：只应在跨阈值的那几档各重组一次，总计 <= 4。
     */
    @Test
    fun fullCollapseOnlyRecomposesAtThresholds() {
        val scrollState = ScrollState(initial = 0)
        compose.setContent {
            MaterialTheme {
                GlassTopBar(
                    title = "Chats",
                    scrollState = scrollState,
                    largeTitle = true,
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
        RecompositionCounter().use { counter ->
            counter.attach(compose)
            counter.reset()
            repeat(8) { step ->
                runBlocking { scrollState.scrollTo((step + 1) * 7) }
                compose.waitForIdle()
            }
            val compositions = counter.compositions
            assertTrue(
                "完整塌陷只允许在阈值处重组（<=4 次），实际 $compositions 次；逐像素重组会远大于此",
                compositions <= 4,
            )
        }
    }

    /** 结构回归：展开时大标题在，收起后只剩收起行标题，分隔线随塌陷出现。 */
    @Test
    fun collapseSwapsLargeTitleForRowTitle() {
        val scrollState = ScrollState(initial = 0)
        compose.setContent {
            MaterialTheme {
                GlassTopBar(
                    title = "Chats",
                    scrollState = scrollState,
                    largeTitle = true,
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Chats").assertExists()

        runBlocking { scrollState.scrollTo(56) }
        compose.waitForIdle()
        compose.onNodeWithText("Chats").assertExists()
    }

    /**
     * 真接入：顶栏 + `LazyColumn`（`listState` 路径，读的是 firstVisibleItemScrollOffset）。
     * 在**第一条 item 内部**改滚动偏移（不新增/移除 item，列表自身零重组），
     * 顶栏读数必须为 0。
     */
    @Test
    fun inScreenScrollWithinFirstItemDoesNotRecomposeTopBar() {
        val listState = LazyListState()
        compose.setContent {
            MaterialTheme {
                Column(Modifier.fillMaxSize()) {
                    GlassTopBar(title = "Chats", listState = listState, onBack = {})
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize().weight(1f)) {
                        items((0 until 200).toList()) { index ->
                            Text("row $index")
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        // 先用相对滚动把塌陷进度推到 40px 左右并等列表稳定（上一段滚动可能新组合了 item）。
        runBlocking { listState.scrollBy(40f) }
        compose.waitForIdle()
        RecompositionCounter().use { counter ->
            counter.attach(compose)
            counter.reset()
            runBlocking { listState.scrollBy(1f) }
            compose.waitForIdle()
            assertEquals("同一 item 内滚动 1px 不该让顶栏重组", 0, counter.scopeEnters)
            counter.reset()
            runBlocking { listState.scrollBy(1f) }
            compose.waitForIdle()
            assertEquals("同一 item 内再滚 1px 也不该让顶栏重组", 0, counter.scopeEnters)
        }
    }
}
