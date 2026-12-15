package com.maodouchat.perf

import androidx.activity.ComponentActivity
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.PostDto
import com.maodouchat.core.model.User
import com.maodouchat.core.model.UserDto
import com.maodouchat.ui.screen.contacts.ContactItem
import com.maodouchat.ui.screen.explore.PostCard
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 通讯录行 / 发现页卡片在「同一 item 内滚动」时不允许重组。
 *
 * 场景：LazyColumn 已经停在某一行中间，再滚 2px（不新增/移除 item）。
 * 行内若还有在组合层逐帧读的动画（在线头像脉冲、点赞弹簧等），这里就会每帧重组。
 * 改后两侧都应为 0。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ContactsExploreScrollRecompositionTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun post(index: Int) = PostDto(
        id = "post-$index",
        author = UserDto(id = "user-$index", name = "作者 $index"),
        content = "第 $index 条动态正文，长度用来撑开卡片，模拟真实信息流。",
        createdAt = 1_797_200_000_000L,
        likeCount = 3,
        commentCount = 2,
    )

    @Test
    fun contactsScrollWithinItemDoesNotRecompose() {
        val listState = LazyListState()
        compose.setContent {
            MaterialTheme {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    items(50) { index ->
                        ContactItem(
                            user = User(id = "u$index", name = "用户 $index", isOnline = index % 2 == 0),
                            onClick = {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        runBlocking { listState.scrollBy(40f) }
        compose.waitForIdle()
        RecompositionCounter().use { counter ->
            counter.attach(compose)
            counter.reset()
            runBlocking { listState.scrollBy(2f) }
            compose.waitForIdle()
            assertEquals(
                "通讯录同一 item 内滚动 2px 不应重组",
                0,
                counter.scopeEnters,
            )
        }
    }

    @Test
    fun exploreScrollWithinItemDoesNotRecompose() {
        val listState = LazyListState()
        compose.setContent {
            MaterialTheme {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    items(20) { index ->
                        PostCard(
                            post = post(index),
                            onLike = {},
                            onComment = {},
                            onDelete = {},
                            onShare = {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        runBlocking { listState.scrollBy(40f) }
        compose.waitForIdle()
        RecompositionCounter().use { counter ->
            counter.attach(compose)
            counter.reset()
            runBlocking { listState.scrollBy(2f) }
            compose.waitForIdle()
            assertEquals(
                "发现页同一 item 内滚动 2px 不应重组",
                0,
                counter.scopeEnters,
            )
        }
    }
}
