package com.maodouchat.ui.screen.contacts

import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.core.model.User
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 通讯录重做交互断言：字母吸顶、搜索展开、好友请求徽标、二维码卡片、失败重试与骨架。 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class ContactsRedesignTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun headerTexts(nodes: List<androidx.compose.ui.semantics.SemanticsNode>): List<String> {
        fun collect(node: androidx.compose.ui.semantics.SemanticsNode): List<String> {
            val own = node.config.getOrNull(SemanticsProperties.Text)?.map { it.text }.orEmpty()
            return own + node.children.flatMap { collect(it) }
        }
        return nodes.flatMap { collect(it) }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Test
    fun `letter header appears per bucket and sticks while scrolling`() {
        val listState = LazyListState()
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(360.dp).height(400.dp)) {
                    LazyColumn(state = listState) {
                        listOf('A', 'B').forEach { letter ->
                            stickyHeader(key = "header_$letter") { ContactsLetterHeader(letter.toString()) }
                            items(
                                List(8) { User(id = "$letter$it", name = "$letter$it") },
                                key = { it.id }
                            ) { user ->
                                ContactItem(user = user, onClick = {})
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        val initialHeaders = compose.onAllNodesWithTag(ContactsLetterHeaderTestTag).fetchSemanticsNodes()
        assertTrue(
            "首屏应出现 A 分组标题，实际=${headerTexts(initialHeaders)}",
            "A" in headerTexts(initialHeaders)
        )

        // A header(0) + 8 rows → B header 位于 index 9
        runBlocking { listState.scrollToItem(9) }
        compose.waitForIdle()

        val stickyHeaders = compose.onAllNodesWithTag(ContactsLetterHeaderTestTag).fetchSemanticsNodes()
        assertTrue(
            "滚动到 B 组后应出现 B 分组标题，实际=${headerTexts(stickyHeaders)}",
            "B" in headerTexts(stickyHeaders)
        )
        val headerTop = compose.onAllNodesWithTag(ContactsLetterHeaderTestTag)
            .onFirst()
            .getUnclippedBoundsInRoot()
            .top
        assertTrue("吸顶标题应贴顶显示，实际 top=${headerTop.value}", headerTop.value <= 1f)
    }

    @Test
    fun `search entry expands into the full search bar`() {
        compose.setContent {
            MaterialTheme {
                var expanded by remember { mutableStateOf(false) }
                val focusRequester = remember { FocusRequester() }
                ContactsSearchSection(
                    expanded = expanded,
                    query = "",
                    onQueryChange = {},
                    onExpand = { expanded = true },
                    focusRequester = focusRequester,
                    showOnlineFilter = false,
                    onlineOnly = false,
                    onToggleOnlineOnly = {}
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithTag(ContactsSearchEntryTestTag).assertIsDisplayed()
        compose.onNodeWithTag(ContactsSearchEntryTestTag).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(context.getString(R.string.contacts_search_placeholder)).assertIsDisplayed()
        assertTrue(
            "点击搜索入口后不应再渲染折叠入口",
            compose.onAllNodesWithTag(ContactsSearchEntryTestTag).fetchSemanticsNodes().isEmpty()
        )
    }

    @Test
    fun `friend requests card shows numeric badge and fires callback`() {
        var opened = 0
        compose.setContent {
            MaterialTheme {
                ContactsTopEntries(
                    pendingRequestCount = 3,
                    onOpenRequests = { opened++ },
                    onOpenMyQrCode = {}
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithTag(ContactsFriendRequestBadgeTestTag, useUnmergedTree = true).assertExists()
        compose.onNodeWithText("3").assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.contacts_friend_requests_incoming)).performClick()
        assertEquals("好友请求卡片点击次数", 1, opened)
    }

    @Test
    fun `my qr card fires its callback`() {
        var opened = 0
        compose.setContent {
            MaterialTheme {
                ContactsMyQrCard(onClick = { opened++ })
            }
        }
        compose.waitForIdle()

        compose.onNodeWithTag(ContactsMyQrCardTestTag).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.profile_my_qr)).performClick()
        assertEquals("我的二维码卡片点击次数", 1, opened)
    }

    @Test
    fun `error state shows retry button and fires retry`() {
        var retries = 0
        compose.setContent {
            MaterialTheme {
                ContactsErrorState(message = "Network unavailable", onRetry = { retries++ })
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText(context.getString(R.string.contacts_load_failed)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.empty_state_retry)).performClick()
        assertEquals("重试按钮点击次数", 1, retries)
    }

    @Test
    fun `loading state renders the row skeleton`() {
        compose.setContent {
            MaterialTheme {
                ContactsLoadingSkeleton(rows = 4)
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(ContactsSkeletonTestTag).assertIsDisplayed()
    }
}
