package com.maodouchat.perf

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.PostDto
import com.maodouchat.core.model.UserDto
import com.maodouchat.domain.calls.CallLogEntry
import com.maodouchat.domain.calls.Direction
import com.maodouchat.domain.calls.State
import com.maodouchat.domain.groups.GroupMemberUi
import com.maodouchat.ui.screen.call.CallHistoryRow
import com.maodouchat.ui.screen.chatdetail.group.MemberRow
import com.maodouchat.ui.screen.explore.PostCard
import com.maodouchat.ui.screen.settings.SettingsItem
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 设置页 / 发现页 / 群详情 / 通话记录 四条页面的行基线（第 11 轮新增）。
 *
 * 口径与 [ContactsBaselineTest]、[RenderBaselineReportTest] 完全一致：
 * `RecompositionCounter.scopeEnters`（GPU 无关），每页两个指标——
 * **单行冷组合**（含 LazyColumn 容器）与**逐行滚动 20 行**的累计。
 *
 * 量的是各页**真实行组件**（`SettingsItem` / `PostCard` / `MemberRow` / `CallHistoryRow`），
 * 不是整页：整页首帧会把「测试脚手架 + 页面骨架」一起算进去，和已有的行级口径不可比。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PageBaselinesTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun measure(key: String, metric: String, note: String, block: () -> Unit): Int {
        compose.setContent { MaterialTheme { key(key.hashCode()) { block() } } }
        compose.waitForIdle()
        val counter = RecompositionCounter()
        counter.attach(compose)
        counter.reset()
        block()
        compose.waitForIdle()
        val enters = counter.scopeEnters
        counter.close()
        RenderReport.record(metric, enters, "scope_enters", "jvm-robolectric", note)
        return enters
    }

    // ── 设置页 ──

    private fun settingsRows(count: Int) = List(count) { index ->
        "设置项 $index"
    }

    @Test
    fun settingsRowColdComposition() {
        var n by mutableIntStateOf(0)
        compose.setContent {
            MaterialTheme {
                key(n) {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(settingsRows(1), key = { it }) { title ->
                            SettingsItem(icon = Icons.Filled.Settings, title = title, onClick = {})
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        val counter = RecompositionCounter()
        counter.attach(compose)
        counter.reset()
        n += 1
        compose.waitForIdle()
        val enters = counter.scopeEnters
        counter.close()
        RenderReport.record(
            "settings_row_cold",
            enters,
            "scope_enters",
            "jvm-robolectric",
            "cold composition of one settings row (incl. LazyColumn)",
        )
        assertTrue("设置行冷组合 $enters 超出上限 $SETTINGS_ROW_COLD_CAP", enters <= SETTINGS_ROW_COLD_CAP)
    }

    @Test
    fun settingsListScrollTwentyRows() {
        val listState = LazyListState()
        val data = settingsRows(50)
        compose.setContent {
            MaterialTheme {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    items(data, key = { it }) { title ->
                        SettingsItem(icon = Icons.Filled.Settings, title = title, onClick = {})
                    }
                }
            }
        }
        compose.waitForIdle()
        val counter = RecompositionCounter()
        counter.attach(compose)
        counter.reset()
        repeat(20) { step -> runBlocking { listState.scrollToItem(step + 1) } }
        compose.waitForIdle()
        val enters = counter.scopeEnters
        counter.close()
        RenderReport.record("settings_scroll_20_rows", enters, "scope_enters", "jvm-robolectric", "scroll 20 rows one by one")
        assertTrue(
            "设置列表逐行滚动 20 行进入 $enters 个 scope，超出上限 $SETTINGS_SCROLL_20_CAP",
            enters <= SETTINGS_SCROLL_20_CAP,
        )
    }

    // ── 发现页 ──

    private fun posts(count: Int) = List(count) { index ->
        PostDto(
            id = "post-$index",
            author = UserDto(id = "user-$index", name = "作者 $index"),
            content = "第 $index 条动态正文，长度用来撑开卡片，模拟真实信息流。",
            createdAt = 1_700_000_000_000L + index * 60_000L,
            likeCount = index,
            commentCount = index / 2,
        )
    }

    @Composable
    private fun PostRow(post: PostDto) {
        PostCard(
            post = post,
            onLike = {},
            onComment = {},
            onDelete = {},
        )
    }

    @Test
    fun exploreRowColdComposition() {
        var n by mutableIntStateOf(0)
        compose.setContent {
            MaterialTheme {
                key(n) {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(posts(1), key = { it.id }) { post -> PostRow(post) }
                    }
                }
            }
        }
        compose.waitForIdle()
        val counter = RecompositionCounter()
        counter.attach(compose)
        counter.reset()
        n += 1
        compose.waitForIdle()
        val enters = counter.scopeEnters
        counter.close()
        RenderReport.record(
            "explore_row_cold",
            enters,
            "scope_enters",
            "jvm-robolectric",
            "cold composition of one post card (incl. LazyColumn)",
        )
        assertTrue("发现页卡片冷组合 $enters 超出上限 $EXPLORE_ROW_COLD_CAP", enters <= EXPLORE_ROW_COLD_CAP)
    }

    @Test
    fun exploreListScrollTwentyRows() {
        val listState = LazyListState()
        val data = posts(50)
        compose.setContent {
            MaterialTheme {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    items(data, key = { it.id }) { post -> PostRow(post) }
                }
            }
        }
        compose.waitForIdle()
        val counter = RecompositionCounter()
        counter.attach(compose)
        counter.reset()
        repeat(20) { step -> runBlocking { listState.scrollToItem(step + 1) } }
        compose.waitForIdle()
        val enters = counter.scopeEnters
        counter.close()
        RenderReport.record("explore_scroll_20_rows", enters, "scope_enters", "jvm-robolectric", "scroll 20 rows one by one")
        assertTrue(
            "发现页逐行滚动 20 行进入 $enters 个 scope，超出上限 $EXPLORE_SCROLL_20_CAP",
            enters <= EXPLORE_SCROLL_20_CAP,
        )
    }

    // ── 群详情 ──

    private fun members(count: Int) = List(count) { index ->
        GroupMemberUi(
            userId = "member-$index",
            name = "群成员 $index",
            role = if (index == 0) "OWNER" else "MEMBER",
            isOnline = index % 3 == 0,
        )
    }

    @Composable
    private fun MemberListRow(member: GroupMemberUi) {
        MemberRow(
            member = member,
            isMe = false,
            canManage = false,
            isOwner = false,
            isUpdating = false,
            onSetTitle = {},
            onPromote = {},
            onDemote = {},
            onTransferOwnership = {},
            onMute = {},
            onRemove = {},
            onOpenProfile = {},
        )
    }

    @Test
    fun groupDetailRowColdComposition() {
        var n by mutableIntStateOf(0)
        compose.setContent {
            MaterialTheme {
                key(n) {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(members(1), key = { it.userId }) { member -> MemberListRow(member) }
                    }
                }
            }
        }
        compose.waitForIdle()
        val counter = RecompositionCounter()
        counter.attach(compose)
        counter.reset()
        n += 1
        compose.waitForIdle()
        val enters = counter.scopeEnters
        counter.close()
        RenderReport.record(
            "groupdetail_row_cold",
            enters,
            "scope_enters",
            "jvm-robolectric",
            "cold composition of one group member row (incl. LazyColumn)",
        )
        assertTrue("群成员行冷组合 $enters 超出上限 $GROUPDETAIL_ROW_COLD_CAP", enters <= GROUPDETAIL_ROW_COLD_CAP)
    }

    @Test
    fun groupDetailListScrollTwentyRows() {
        val listState = LazyListState()
        val data = members(50)
        compose.setContent {
            MaterialTheme {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    items(data, key = { it.userId }) { member -> MemberListRow(member) }
                }
            }
        }
        compose.waitForIdle()
        val counter = RecompositionCounter()
        counter.attach(compose)
        counter.reset()
        repeat(20) { step -> runBlocking { listState.scrollToItem(step + 1) } }
        compose.waitForIdle()
        val enters = counter.scopeEnters
        counter.close()
        RenderReport.record("groupdetail_scroll_20_rows", enters, "scope_enters", "jvm-robolectric", "scroll 20 rows one by one")
        assertTrue(
            "群成员列表逐行滚动 20 行进入 $enters 个 scope，超出上限 $GROUPDETAIL_SCROLL_20_CAP",
            enters <= GROUPDETAIL_SCROLL_20_CAP,
        )
    }

    // ── 通话记录 ──

    private fun callEntries(count: Int) = List(count) { index ->
        CallLogEntry(
            id = "call-$index",
            peerId = "peer-$index",
            peerName = "联系人 $index",
            isVideo = index % 4 == 0,
            direction = if (index % 2 == 0) Direction.INCOMING else Direction.OUTGOING,
            state = if (index % 5 == 0) State.MISSED else State.ANSWERED,
            startedAt = 1_700_000_000_000L + index * 60_000L,
            durationMs = if (index % 5 == 0) 0L else 42_000L,
        )
    }

    @Composable
    private fun CallLogListRow(entry: CallLogEntry) {
        CallHistoryRow(entry = entry, searchQuery = "", onClick = {}, onLongClick = {})
    }

    @Test
    fun callLogRowColdComposition() {
        var n by mutableIntStateOf(0)
        compose.setContent {
            MaterialTheme {
                key(n) {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(callEntries(1), key = { it.id }) { entry -> CallLogListRow(entry) }
                    }
                }
            }
        }
        compose.waitForIdle()
        val counter = RecompositionCounter()
        counter.attach(compose)
        counter.reset()
        n += 1
        compose.waitForIdle()
        val enters = counter.scopeEnters
        counter.close()
        RenderReport.record(
            "calllog_row_cold",
            enters,
            "scope_enters",
            "jvm-robolectric",
            "cold composition of one call-log row (incl. LazyColumn)",
        )
        assertTrue("通话记录行冷组合 $enters 超出上限 $CALLLOG_ROW_COLD_CAP", enters <= CALLLOG_ROW_COLD_CAP)
    }

    @Test
    fun callLogListScrollTwentyRows() {
        val listState = LazyListState()
        val data = callEntries(50)
        compose.setContent {
            MaterialTheme {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    items(data, key = { it.id }) { entry -> CallLogListRow(entry) }
                }
            }
        }
        compose.waitForIdle()
        val counter = RecompositionCounter()
        counter.attach(compose)
        counter.reset()
        repeat(20) { step -> runBlocking { listState.scrollToItem(step + 1) } }
        compose.waitForIdle()
        val enters = counter.scopeEnters
        counter.close()
        RenderReport.record("calllog_scroll_20_rows", enters, "scope_enters", "jvm-robolectric", "scroll 20 rows one by one")
        assertTrue(
            "通话记录逐行滚动 20 行进入 $enters 个 scope，超出上限 $CALLLOG_SCROLL_20_CAP",
            enters <= CALLLOG_SCROLL_20_CAP,
        )
    }

    companion object {
        /**
         * 首次量定（第 11 轮，`emulator` 无关的 JVM scope 计数），之后只许降。
         *
         * | 页面 | 单行冷组合 | 滚动 20 行 |
         * |---|---|---|
         * | 设置页（`SettingsItem`） | 36 | 540 |
         * | 发现页（`PostCard`） | 70 | 1220 |
         * | 群详情（`MemberRow`） | 32 | 421 |
         * | 通话记录（`CallHistoryRow`） | 35 | 475 |
         */
        const val SETTINGS_ROW_COLD_CAP = 36
        const val SETTINGS_SCROLL_20_CAP = 540
        const val EXPLORE_ROW_COLD_CAP = 70
        const val EXPLORE_SCROLL_20_CAP = 1220
        const val GROUPDETAIL_ROW_COLD_CAP = 32
        const val GROUPDETAIL_SCROLL_20_CAP = 421
        const val CALLLOG_ROW_COLD_CAP = 35
        const val CALLLOG_SCROLL_20_CAP = 475

        @JvmStatic
        @AfterClass
        fun flushReport() {
            RenderReport.flush()
        }
    }
}
