package com.maodouchat.ui.screen.explore

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.maodouchat.core.realtime.RealtimeDomainEvent
import com.maodouchat.security.BackgroundSessionGate
import com.maodouchat.session.AppRuntime
import com.maodouchat.session.CurrentSession
import kotlinx.coroutines.flow.filter

/**
 * 作者主页的「评论数必须刷新」副作用：前台恢复 + 评论变更事件。
 *
 * 作者主页的动态列表是**一次性快照**：`post.commentCount` 在首屏加载后不会自己变。
 * 别人删掉一条评论时，服务端 `posts.commentCount` 已经变了，但只要页面还开着，
 * 这里没有重新拉取，就会一直显示旧数字（QA：页面 1，接口 0）。
 *
 * 两条触发路径都走同一个非破坏性首页刷新，保留已翻页加载的更旧动态：
 * - ON_RESUME：从后台/其它页面回来时收敛；
 * - POST_COMMENTS_CHANGED：停留本页且 WS 在线时收敛。
 */
@Composable
internal fun AuthorProfileRefreshEffect(authorId: String, viewModel: AuthorProfileViewModel) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, authorId, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            // 首屏还没加载完时不要和 load() 抢：首页刷新会取消首屏的 loadJob。
            if (event == Lifecycle.Event.ON_RESUME && viewModel.uiState.value.posts.isNotEmpty()) {
                viewModel.refreshOnForeground(authorId)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(authorId, viewModel) {
        val events = AppRuntime.realtimeDispatcherOrNull(viewModel.getApplication())?.socialEvents ?: return@LaunchedEffect
        events.filter { shouldRefreshAuthorPosts(it, CurrentSession.ownerUserId()) }
            .collect { event ->
                // 只认「本页已展示的动态」：别人的动态不该把本页整页重拉一遍。
                val knownPostIds = viewModel.uiState.value.posts.map { it.id }
                if (event.targetId in knownPostIds) viewModel.refreshOnForeground(authorId)
            }
    }
}

/** 评论增删改的领域事件名（与 `WebSocketEventBridge` 的 `SocialUpdate.kind` 同一约定）。 */
internal const val POST_COMMENTS_CHANGED = "post_comments_changed"

internal fun shouldRefreshAuthorPosts(event: RealtimeDomainEvent.SocialUpdate, currentUserId: String) =
    event.kind == POST_COMMENTS_CHANGED &&
        currentUserId.isNotBlank() &&
        BackgroundSessionGate.mayContinue(currentUserId)
