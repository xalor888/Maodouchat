package com.maodouchat.ui.screen.explore

import androidx.lifecycle.viewModelScope
import com.maodouchat.core.model.AuthorProfileUiState
import com.maodouchat.core.model.PostDto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 作者主页的「非破坏性首页刷新」：从 [AuthorProfileViewModel] 抽出的前台/评论事件刷新路径。
 *
 * 为什么单独成文件：`AuthorProfileViewModel` 已贴着 app 源码前 20 的行数棘轮，
 * 刷新逻辑再有增改就会把整个 ViewModel 推过窗口。这里只搬移，行为不变。
 */
internal class AuthorProfileRefreshController(
    private val state: MutableStateFlow<AuthorProfileUiState>,
    private val loadPosts: suspend (limit: Int, before: Long?, beforeId: String?, authorId: String) -> Result<List<PostDto>>,
    private val pageSize: Int,
    private val bumpGeneration: () -> Long,
    private val scope: CoroutineScope,
) {
    private var refreshJob: Job? = null

    /**
     * 刷新自己持有独立的世代发号器：刷新一旦开始，在途的 `loadMore` 结果就必须作废
     * （否则旧翻页会盖在刷新后的首页上）。`load()` 的世代由 ViewModel 自己发号。
     */
    /** 只由刷新自己的协程读写，不需要跨线程可见性。 */
    private var refreshGeneration = 0L

    /** `load()` 开始新一轮内容世代时调用：取消在途刷新，避免它把列表改回去。 */
    fun cancelInFlight() {
        refreshJob?.cancel()
    }

    fun refresh(authorId: String) {
        // 没有任何内容可刷新时直接 no-op：首屏还没落地（或首屏失败、列表为空）时，
        // 一次前台/事件刷新不能凭空改写 hasMore，也要避免与 load() 抢同一个 loadJob。
        val current = state.value
        if (authorId.isBlank() || current.isLoading || current.posts.isEmpty()) return
        val ownerUserId = com.maodouchat.session.CurrentSession.ownerUserId()
        if (!com.maodouchat.session.CurrentSession.hasSession() || ownerUserId.isBlank()) return
        // 抬高内容世代：在途 loadMore 的结果随之作废，不能盖回刷新后的首页。
        val refreshRun = ++refreshGeneration
        bumpGeneration()
        refreshJob?.cancel()
        val job = scope.launch {
            try {
                if (!com.maodouchat.security.BackgroundSessionGate.mayContinue(ownerUserId)) return@launch
                loadPosts(pageSize, null, null, authorId).fold(
                    onSuccess = { posts ->
                        if (refreshGeneration == refreshRun &&
                            com.maodouchat.session.CurrentSession.snapshot().userId == ownerUserId
                        ) {
                            state.update { snapshot ->
                                // 只替换首页并保留已翻页加载的更旧动态：不把用户滚动出来的列表截断，
                                // 同时让首页评论数等聚合字段回到服务端最新值。
                                val refreshedIds = posts.map { it.id }.toSet()
                                val olderPosts = snapshot.posts.filter { it.id !in refreshedIds }
                                snapshot.copy(
                                    author = snapshot.author ?: posts.firstOrNull()?.author,
                                    posts = posts + olderPosts,
                                    hasMore = if (olderPosts.isEmpty()) posts.size >= pageSize else snapshot.hasMore,
                                    isLoading = false
                                )
                            }
                        }
                    },
                    onFailure = { _ ->
                        if (refreshGeneration == refreshRun &&
                            com.maodouchat.session.CurrentSession.snapshot().userId == ownerUserId
                        ) {
                            // 后台刷新失败不改写内容：保留已展示的列表，不把一次网络抖动变成错误横幅。
                            state.update { it.copy(isLoading = false) }
                        }
                    }
                )
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            }
        }
        refreshJob = job
        job.invokeOnCompletion {
            if (refreshJob === job) refreshJob = null
        }
    }
}
