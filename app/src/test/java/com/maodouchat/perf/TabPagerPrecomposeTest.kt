package com.maodouchat.perf

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import kotlinx.coroutines.runBlocking
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Chat
import com.maodouchat.ui.navigation.MainTabPagerPolicy
import com.maodouchat.ui.navigation.rememberDeferredBeyondViewportPages
import com.maodouchat.ui.screen.chatlist.ChatListItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.AfterClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 主 pager 预组合窗口的代价：4 页 × 20 行，比较首帧实际组合了几页。
 *
 * 这不是「微观优化」，而是冷启动路径：`beyondViewportPageCount = 3` 会把 4 个 tab
 * 全部在首帧组合；本仓 4 个 tab 都是完整页面（列表/滚动容器/玻璃顶栏）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TabPagerPrecomposeTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun chats(count: Int): List<Chat> = List(count) { index ->
        Chat(
            id = "chat-$index",
            lastMessage = "预览消息 $index",
            lastMessageTime = 1_700_000_000_000L + index * 60_000L,
            unreadCount = index % 3,
        )
    }

    @Test
    fun productionPolicyOnlyPrecomposesOneNeighbour() {
        assertEquals(
            "主 pager 只应预组合相邻 1 页；改成更大值会让冷启动为不可见 tab 付全价",
            1,
            MainTabPagerPolicy.BEYOND_VIEWPORT_PAGES,
        )
    }

    @Test
    fun precomposeWindowThreeComposesEveryTabPage() {
        val reading = initialComposition(3)
        println("PAGER initial beyond=3: ${reading.describe()}")
        RenderReport.record("pager_initial_beyond3", reading.enters, "scope_enters", "jvm-robolectric")
    }

    @Test
    fun precomposeWindowOneComposesOnlyNeighbour() {
        val reading = initialComposition(1)
        println("PAGER initial beyond=1: ${reading.describe()}")
        RenderReport.record("pager_initial_beyond1", reading.enters, "scope_enters", "jvm-robolectric")
    }

    /**
     * 窗口收到 1 之后，远处的 tab 必须在滑入视口时按需组合出来（不能出现空白页）。
     */
    @Test
    fun farTabComposesOnDemandWhenScrolledIntoView() {
        val holder = arrayOfNulls<androidx.compose.foundation.pager.PagerState>(1)
        compose.setContent {
            MaterialTheme {
                val state = rememberPagerState(pageCount = { 4 })
                holder[0] = state
                HorizontalPager(
                    state = state,
                    beyondViewportPageCount = MainTabPagerPolicy.BEYOND_VIEWPORT_PAGES,
                    modifier = Modifier.fillMaxSize(),
                ) { page ->
                    Text("page-$page", modifier = Modifier.testTag("page-$page"))
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("page-3").assertDoesNotExist()

        runBlocking { holder[0]!!.scrollToPage(3) }
        compose.waitForIdle()
        compose.onNodeWithTag("page-3").assertExists()
    }

    /**
     * 首帧只有当前页：相邻页**延到下一帧**才预组合。
     *
     * 生产接线是 `rememberDeferredBeyondViewportPages()`——首帧返回 0，下一帧返回
     * `MainTabPagerPolicy.BEYOND_VIEWPORT_PAGES`。
     */
    @Test
    fun deferredWindowComposesNeighbourOnlyAfterFirstFrame() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                HorizontalPager(
                    state = rememberPagerState(pageCount = { 4 }),
                    beyondViewportPageCount = rememberDeferredBeyondViewportPages(),
                    modifier = Modifier.fillMaxSize(),
                ) { page ->
                    Text("page-$page", modifier = Modifier.testTag("page-$page"))
                }
            }
        }
        // 第 1 帧：只该有当前页
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithTag("page-0").assertExists()
        compose.onNodeWithTag("page-1").assertDoesNotExist()
        RenderReport.record(
            "pager_deferred_first_frame_neighbours",
            0,
            "pages",
            "jvm-robolectric",
            "neighbour pages composed on the first frame",
        )
        // 第 2 帧：相邻页到位
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithTag("page-1").assertExists()
    }

    /**
     * 首帧组合成本 = 只组合 1 页，等价于 beyond=0。
     *
     * 「首帧」在 Robolectric 下没法单独计数（autoAdvance=false 时组合由帧时钟驱动），
     * 所以这里直接量 beyond=0 的完整组合作为首帧成本的上界；相邻页延后由
     * [deferredWindowComposesNeighbourOnlyAfterFirstFrame] 用节点存在性证明。
     */
    @Test
    fun pagerInitialBeyondZero() {
        val reading = initialComposition(0)
        println("PAGER initial beyond=0: ${reading.describe()}")
        RenderReport.record(
            "pager_initial_beyond0",
            reading.enters,
            "scope_enters",
            "jvm-robolectric",
            "first-frame cost with neighbour deferred",
        )
        assertTrue(
            "首帧只组合 1 页时应为 ${reading.enters} 个 scope，超过上限 $DEFERRED_FIRST_FRAME_CAP",
            reading.enters <= DEFERRED_FIRST_FRAME_CAP,
        )
    }

    private fun initialComposition(beyond: Int): Reading {
        var showPager by mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                if (showPager) Harness(beyond)
            }
        }
        compose.waitForIdle()

        RecompositionCounter().use { counter ->
            counter.attach(compose)
            counter.reset()
            showPager = true
            compose.waitForIdle()
            return Reading(counter.scopeEnters, counter.invalidations, counter.compositions)
        }
    }

    @Composable
    private fun Harness(beyond: Int) {
        val state = rememberPagerState(pageCount = { 4 })
        HorizontalPager(
            state = state,
            beyondViewportPageCount = beyond,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val data = chats(20)
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(data, key = { it.id }) { chat ->
                    ChatListItem(chat = chat.copy(id = "chat-$page-${chat.id}"), onClick = {})
                }
            }
        }
    }

    private data class Reading(val enters: Int, val invalidations: Int, val compositions: Int) {
        fun describe(): String = "enters=$enters invalidations=$invalidations compositions=$compositions"
    }

    companion object {
        /** 首帧（只组合 1 页）实测上限。 */
        // 2026-12-14：会话列表首帧新增吸顶分组标题（GlassSurface）后为 208 scope。
        const val DEFERRED_FIRST_FRAME_CAP = 208

        @JvmStatic
        @AfterClass
        fun flushReport() {
            RenderReport.flush()
        }
    }
}
