package com.maodouchat.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.navigation.MainTab
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 主 pager 的 Tab 同步与「设置页锁横滑」。
 *
 * 用轻量页内容驱动 [MainTabPagerTabSync] 与 [mainTabPagerUserScrollEnabled] 的生产接线；
 * 真实 [MainTabPager] 的四页会拉起会话/联系人/设置整棵界面，Robolectric 无法组合。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MainTabPagerTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var selectedTab by mutableIntStateOf(MainTab.CHATS)
    private lateinit var pagerState: PagerState

    private fun setPager() {
        selectedTab = MainTab.CHATS
        compose.setContent {
            MaterialTheme {
                val state = rememberPagerState(initialPage = MainTab.CHATS, pageCount = { 4 })
                pagerState = state
                MainTabPagerTabSync(
                    pagerState = state,
                    selectedTab = selectedTab,
                    onSelectedTabChange = { selectedTab = it },
                )
                HorizontalPager(
                    state = state,
                    userScrollEnabled = mainTabPagerUserScrollEnabled(
                        pagerState = state,
                        selectedTab = selectedTab,
                        chatSelectionMode = false,
                    ),
                    modifier = Modifier.fillMaxSize().testTag(PAGER_TAG),
                ) { page ->
                    Text("page-$page", modifier = Modifier.testTag("page-$page"))
                }
                Text("highlight=$selectedTab", modifier = Modifier.testTag(HIGHLIGHT_TAG))
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun swipingBackToChatsUpdatesBottomBarHighlight() {
        setPager()
        // 底栏切到 Contacts：只改导航状态，pager 由同步 effect 滚过去。
        compose.runOnIdle { selectedTab = MainTab.CONTACTS }
        compose.waitForIdle()
        assertEquals(MainTab.CONTACTS, pagerState.currentPage)

        // 左滑（内容右移）回到 Chats。
        compose.onNodeWithTag(PAGER_TAG).performTouchInput { swipeRight() }
        compose.waitForIdle()

        assertEquals(MainTab.CHATS, pagerState.currentPage)
        assertEquals("底栏高亮必须跟着 pager 回到 Chats", MainTab.CHATS, selectedTab)
        compose.onNodeWithTag(HIGHLIGHT_TAG).assertTextEquals("highlight=${MainTab.CHATS}")
    }

    @Test
    fun settingsPageLocksGesturesAndLeavingRestoresThem() {
        setPager()
        compose.runOnIdle { selectedTab = MainTab.SETTINGS }
        compose.waitForIdle()
        assertEquals(MainTab.SETTINGS, pagerState.currentPage)
        assertFalse(
            "pager 停靠在设置页时必须锁横滑",
            mainTabPagerUserScrollEnabled(pagerState, selectedTab, chatSelectionMode = false),
        )

        // 设置页锁住：横滑不改变页面。
        compose.onNodeWithTag(PAGER_TAG).performTouchInput { swipeRight() }
        compose.waitForIdle()
        assertEquals(MainTab.SETTINGS, pagerState.currentPage)

        // 模拟 pager 被移出设置页（动画被打断/外部滚动），此时 selectedTab 还是旧值。
        runBlocking { pagerState.scrollToPage(MainTab.CHATS) }
        compose.waitForIdle()

        assertEquals(MainTab.CHATS, pagerState.currentPage)
        assertEquals("pager 离开设置页后高亮必须同步", MainTab.CHATS, selectedTab)
        assertTrue(
            "离开设置页后横滑必须恢复",
            mainTabPagerUserScrollEnabled(pagerState, selectedTab, chatSelectionMode = false),
        )

        compose.onNodeWithTag(PAGER_TAG).performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals(MainTab.CONTACTS, pagerState.currentPage)
    }

    @Test
    fun staleSettingsSelectionDoesNotLockWhilePagerIsElsewhere() {
        setPager()
        assertEquals(MainTab.CHATS, pagerState.currentPage)
        assertTrue(
            "selectedTab 指向设置页但 pager 还在 Chats 时不能锁手势",
            mainTabPagerUserScrollEnabled(
                pagerState = pagerState,
                selectedTab = MainTab.SETTINGS,
                chatSelectionMode = false,
            ),
        )
    }

    private companion object {
        const val PAGER_TAG = "main-tab-pager"
        const val HIGHLIGHT_TAG = "main-tab-highlight"
    }
}
