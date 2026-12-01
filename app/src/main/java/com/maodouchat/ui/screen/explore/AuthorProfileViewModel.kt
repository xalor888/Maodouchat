package com.maodouchat.ui.screen.explore

import android.app.Application

import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.maodouchat.R
import com.maodouchat.core.model.PostDto
import com.maodouchat.core.model.AuthorProfileUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.maodouchat.core.model.ExploreFeedPolicy
import com.maodouchat.domain.conversation.ExploreLikeTogglePolicy
import com.maodouchat.domain.conversation.ExplorePostLookupPolicy
import com.maodouchat.domain.conversation.ExplorePostReplacePolicy
import com.maodouchat.data.repository.UserNetworkRepository
import com.maodouchat.data.repository.ModerationNetworkRepository
import com.maodouchat.data.repository.PostNetworkRepository
import com.maodouchat.data.repository.AccountSecurityNetworkRepository

private const val AUTHOR_PAGE_SIZE = 40

class AuthorProfileViewModel @JvmOverloads constructor(
    application: Application,
    private val loadAuthor: suspend (authorId: String) -> Result<com.maodouchat.core.model.UserDto> =
        { authorId -> UserNetworkRepository().user(userId = authorId) },
    private val loadBlockedUserIds: suspend () -> Result<List<String>> =
        { ModerationNetworkRepository().blockedUserIds() },
    private val loadPosts: suspend (limit: Int, before: Long?, beforeId: String?, authorId: String) -> Result<List<PostDto>> =
        { limit, before, beforeId, authorId ->
            PostNetworkRepository().posts(limit = limit, before = before, beforeId = beforeId, authorId = authorId)
        },
    /**
     * 实时评论事件源。默认走生产分发器；单测注入替身即可驱动真实的
     * [AuthorProfileRefreshEffect]，而不必构造整个 `MaodouchatApp`。
     */
    private val socialEventsProvider: (Application) -> kotlinx.coroutines.flow.Flow<com.maodouchat.core.realtime.RealtimeDomainEvent.SocialUpdate>? =
        { application -> com.maodouchat.session.AppRuntime.realtimeDispatcherOrNull(application)?.socialEvents },
) : AndroidViewModel(application) {
    internal fun socialEvents() = socialEventsProvider(getApplication())

    private var loadGeneration = 0L
    /** 单独的发号器：只用于「谁还拥有 isLoadingMore 这个标志」，与内容世代解耦。 */
    private var loadMoreRunGeneration = 0L
    private var loadJob: kotlinx.coroutines.Job? = null
    private val loadMoreMutex = Mutex()
    private val _uiState = MutableStateFlow(AuthorProfileUiState())
    val uiState: StateFlow<AuthorProfileUiState> = _uiState.asStateFlow()

    private fun text(id: Int): String = getApplication<Application>().getString(id)
    private fun text(id: Int, vararg args: Any): String = getApplication<Application>().getString(id, *args)

    fun refreshOnForeground(authorId: String) = refreshPosts(authorId)

    private fun refreshPosts(authorId: String) {
        // 没有任何内容可刷新时直接 no-op：首屏还没落地（或首屏失败、列表为空）时，
        // 一次前台/事件刷新不能凭空改写 hasMore，也要避免与 load() 抢同一个 loadJob。
        val current = _uiState.value
        if (authorId.isBlank() || current.isLoading || current.posts.isEmpty()) return
        val ownerUserId = com.maodouchat.session.CurrentSession.ownerUserId()
        if (!com.maodouchat.session.CurrentSession.hasSession() || ownerUserId.isBlank()) return
        val generation = ++loadGeneration
        loadJob?.cancel()
        val job = viewModelScope.launch {
            try {
                if (!com.maodouchat.security.BackgroundSessionGate.mayContinue(ownerUserId)) return@launch
                loadPosts(AUTHOR_PAGE_SIZE, null, null, authorId).fold(
                    onSuccess = { posts ->
                        if (loadGeneration == generation && com.maodouchat.session.CurrentSession.snapshot().userId == ownerUserId) {
                            _uiState.update { state ->
                                // 只替换首页并保留已翻页加载的更旧动态：不把用户滚动出来的列表截断，
                                // 同时让首页评论数等聚合字段回到服务端最新值。
                                val refreshedIds = posts.map { it.id }.toSet()
                                val olderPosts = state.posts.filter { it.id !in refreshedIds }
                                state.copy(
                                    author = state.author ?: posts.firstOrNull()?.author,
                                    posts = posts + olderPosts,
                                    hasMore = if (olderPosts.isEmpty()) posts.size >= AUTHOR_PAGE_SIZE else state.hasMore,
                                    isLoading = false
                                )
                            }
                        }
                    },
                    onFailure = { error ->
                        if (loadGeneration == generation && com.maodouchat.session.CurrentSession.snapshot().userId == ownerUserId) {
                            // 后台刷新失败不改写内容：保留已展示的列表，不把一次网络抖动变成错误横幅。
                            _uiState.update { it.copy(isLoading = false) }
                        }
                    }
                )
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            }
        }
        loadJob = job
        job.invokeOnCompletion {
            if (loadJob === job) loadJob = null
        }
    }

    /**
     * 撤销「某一次」翻页对 [AuthorProfileUiState.isLoadingMore] 的占用。
     * 只有仍是最后一次翻页时才写，避免过期任务把新一轮翻页的加载态提前清掉。
     */
    private fun clearLoadingMore(loadMoreRun: Long) {
        if (loadMoreRunGeneration == loadMoreRun) {
            _uiState.update { it.copy(isLoadingMore = false) }
        }
    }

    fun load(authorId: String) {
        if (authorId.isBlank()) {
            _uiState.update {
                it.copy(isLoading = false, errorMessage = text(R.string.explore_author_load_failed))
            }
            return
        }
        val loadOwnerUserId = com.maodouchat.session.CurrentSession.ownerUserId()
        if (!com.maodouchat.session.CurrentSession.hasSession() || loadOwnerUserId.isBlank()) {
            _uiState.update { it.copy(isLoading = false, errorMessage = text(R.string.error_session_expired)) }
            return
        }
        val generation = ++loadGeneration
        loadJob?.cancel()
        _uiState.update {
            it.copy(
                currentUserId = loadOwnerUserId,
                author = null,
                posts = emptyList(),
                updatingPostIds = emptySet(),
                isLoading = true,
                isLoadingMore = false,
                hasMore = true,
                errorMessage = null
            )
        }
        val job = viewModelScope.launch {
            try {
                if (!com.maodouchat.security.BackgroundSessionGate.mayContinue(
                    expectedUserId = loadOwnerUserId,
                )
                ) {
                    if (loadGeneration == generation) {
                        _uiState.update { it.copy(isLoading = false) }
                    }
                    return@launch
                }
                loadAuthor(authorId).onSuccess { author ->
                    if (!com.maodouchat.security.BackgroundSessionGate.mayContinue(
                        expectedUserId = loadOwnerUserId,
                    )
                    ) {
                        return@onSuccess
                    }
                    if (loadGeneration == generation) {
                        _uiState.update { it.copy(author = author) }
                    }
                }.onFailure { error ->
                    if (loadGeneration == generation && com.maodouchat.session.CurrentSession.snapshot().userId == loadOwnerUserId) {
                        _uiState.update { it.copy(errorMessage = error.message ?: text(R.string.explore_author_load_failed)) }
                    }
                }
                // 1.287：加载拉黑状态（决定操作按钮显示「拉黑」还是「解除拉黑」）
                loadBlockedUserIds().onSuccess { blockedIds ->
                    if (loadGeneration == generation && com.maodouchat.session.CurrentSession.snapshot().userId == loadOwnerUserId) {
                        _uiState.update { it.copy(isBlocked = authorId in blockedIds) }
                    }
                }
                if (!com.maodouchat.security.BackgroundSessionGate.mayContinue(
                    expectedUserId = loadOwnerUserId,
                )
                ) {
                    if (loadGeneration == generation) {
                        _uiState.update { it.copy(isLoading = false) }
                    }
                    return@launch
                }
                // 拉作者全部动态
                loadPosts(AUTHOR_PAGE_SIZE, null, null, authorId).fold(
                    onSuccess = { posts ->
                        if (!com.maodouchat.security.BackgroundSessionGate.mayContinue(
                            expectedUserId = loadOwnerUserId,
                        )
                        ) {
                            return@fold
                        }
                        if (loadGeneration == generation) {
                            _uiState.update {
                                it.copy(
                                    author = it.author ?: posts.firstOrNull()?.author,
                                    posts = posts,
                                    isLoading = false,
                                    hasMore = posts.size >= AUTHOR_PAGE_SIZE,
                                    errorMessage = if (it.author == null && posts.isEmpty()) it.errorMessage else null
                                )
                            }
                        }
                    },
                    onFailure = { error ->
                        if (loadGeneration == generation && com.maodouchat.session.CurrentSession.snapshot().userId == loadOwnerUserId) {
                            _uiState.update {
                                it.copy(isLoading = false, errorMessage = error.message ?: text(R.string.explore_author_load_failed))
                            }
                        }
                    }
                )
            } catch (error: kotlinx.coroutines.CancellationException) {
                if (loadGeneration == generation) {
                    _uiState.update { it.copy(isLoading = false) }
                }
                throw error
            }
        }
        loadJob = job
        job.invokeOnCompletion {
            if (loadJob === job) loadJob = null
        }
    }

    fun loadMore(authorId: String) {
        val snapshot = _uiState.value
        if (snapshot.isLoading || snapshot.isLoadingMore || !snapshot.hasMore || snapshot.posts.isEmpty()) return
        val cursor = ExploreFeedPolicy.oldestCursor(snapshot.posts) ?: return
        val ownerUserId = com.maodouchat.session.CurrentSession.ownerUserId()
        val generation = loadGeneration
        val loadMoreRun = ++loadMoreRunGeneration
        viewModelScope.launch {
            loadMoreMutex.withLock {
                val state = _uiState.value
                if (loadGeneration != generation || state.isLoadingMore || !state.hasMore) return@withLock
                if (!com.maodouchat.session.CurrentSession.hasSession()) return@withLock
                _uiState.update { it.copy(isLoadingMore = true, errorMessage = null) }
                try {
                    if (!com.maodouchat.security.BackgroundSessionGate.mayContinue(
                        expectedUserId = ownerUserId,
                    )
                    ) {
                        _uiState.update { it.copy(isLoadingMore = false) }
                        return@withLock
                    }
                    loadPosts(AUTHOR_PAGE_SIZE, cursor.createdAt, cursor.postId, authorId).fold(
                        onSuccess = { posts ->
                            if (loadGeneration == generation && com.maodouchat.session.CurrentSession.snapshot().userId == ownerUserId) {
                                _uiState.update {
                                    it.copy(
                                        posts = (it.posts + posts).distinctBy(PostDto::id),
                                        isLoadingMore = false,
                                        hasMore = posts.size >= AUTHOR_PAGE_SIZE
                                    )
                                }
                            } else {
                                // 内容世代已被 refresh 抬高：结果作废，但 isLoadingMore 是 THIS
                                // 次翻页自己置的，必须由它自己撤掉——否则 refresh 之后
                                // isLoadingMore 永久为 true，loadMore() 的入口判断会一直提前返回。
                                clearLoadingMore(loadMoreRun)
                            }
                        },
                        onFailure = { error ->
                            if (loadGeneration == generation && com.maodouchat.session.CurrentSession.snapshot().userId == ownerUserId) {
                                _uiState.update {
                                    it.copy(
                                        isLoadingMore = false,
                                        errorMessage = error.message ?: text(R.string.explore_load_more_failed)
                                    )
                                }
                            } else {
                                clearLoadingMore(loadMoreRun)
                            }
                        }
                    )
                } catch (error: kotlinx.coroutines.CancellationException) {
                    if (loadGeneration == generation) {
                        _uiState.update { it.copy(isLoadingMore = false) }
                    } else {
                        clearLoadingMore(loadMoreRun)
                    }
                    throw error
                }
            }
        }
    }

    /** 1.287：拉黑/解除拉黑（与 ChatDetail.blockContact/unblockContact 同模式）。 */
    fun toggleBlock(authorId: String) {
        val ownerUserId = com.maodouchat.session.CurrentSession.ownerUserId()
        if (authorId.isBlank() || authorId == ownerUserId) return
        val target = _uiState.value.author ?: return
        if (_uiState.value.isBlocking) return
        val wantBlock = !_uiState.value.isBlocked
        if (wantBlock && !com.maodouchat.util.RuntimeFlags.isEnabled(getApplication(), com.maodouchat.util.RuntimeFlags.BLOCK_REPORT)) {
            _uiState.update { it.copy(infoMessage = text(R.string.feature_disabled_by_admin)) }
            return
        }
        if (!com.maodouchat.session.CurrentSession.hasSession() || ownerUserId.isBlank()) {
            _uiState.update { it.copy(errorMessage = text(R.string.error_session_expired)) }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isBlocking = true, infoMessage = null) }
            try {
                if (!com.maodouchat.security.BackgroundSessionGate.mayContinue(
                    expectedUserId = ownerUserId,
                )
                ) {
                    _uiState.update { it.copy(isBlocking = false) }
                    return@launch
                }
                val request = if (wantBlock) ModerationNetworkRepository().blockUser(userId = authorId) else AccountSecurityNetworkRepository().unblock(userId = authorId)
                request.fold(
                    onSuccess = {
                        if (com.maodouchat.session.CurrentSession.snapshot().userId != ownerUserId) return@fold
                        val message = if (wantBlock) {
                            text(R.string.explore_author_blocked_done, target.name)
                        } else {
                            text(R.string.explore_author_unblocked_done, target.name)
                        }
                        _uiState.update { st ->
                            st.copy(
                                isBlocked = wantBlock,
                                isBlocking = false,
                                infoMessage = message,
                                // 拉黑后本地移除该作者动态（服务端同频过滤）
                                posts = if (wantBlock) emptyList() else st.posts
                            )
                        }
                    },
                    onFailure = { error ->
                        _uiState.update { it.copy(isBlocking = false, infoMessage = text(if (wantBlock) R.string.explore_author_block_failed else R.string.explore_author_unblock_failed)) }
                    }
                )
            } catch (error: kotlinx.coroutines.CancellationException) {
                _uiState.update { it.copy(isBlocking = false) }
                throw error
            } catch (_: Exception) {
                _uiState.update { it.copy(isBlocking = false, infoMessage = text(if (wantBlock) R.string.explore_author_block_failed else R.string.explore_author_unblock_failed)) }
            }
        }
    }

    fun toggleLike(post: PostDto) {
        val likeOwnerUserId = com.maodouchat.session.CurrentSession.ownerUserId()
        if (!com.maodouchat.session.CurrentSession.hasSession() || likeOwnerUserId.isBlank()) {
            _uiState.update { it.copy(errorMessage = text(R.string.error_session_expired)) }
            return
        }
        val currentPost = ExplorePostLookupPolicy.findById(_uiState.value.posts, post.id) ?: return
        if (post.id in _uiState.value.updatingPostIds) return
        val generation = loadGeneration
        val toggled = ExploreLikeTogglePolicy.toggle(currentPost.likeCount, currentPost.likedByMe)
        val optimistic = currentPost.copy(
            likedByMe = toggled.likedByMe,
            likeCount = toggled.likeCount
        )
        _uiState.update { state ->
            state.copy(
                posts = ExplorePostReplacePolicy.replace(state.posts, post.id, optimistic),
                updatingPostIds = state.updatingPostIds + post.id,
                errorMessage = null
            )
        }
        viewModelScope.launch {
            try {
                if (!com.maodouchat.security.BackgroundSessionGate.mayContinue(
                    expectedUserId = likeOwnerUserId,
                )
                ) {
                    _uiState.update { state ->
                        state.copy(
                            posts = ExplorePostReplacePolicy.replace(state.posts, post.id, currentPost),
                            updatingPostIds = state.updatingPostIds - post.id
                        )
                    }
                    return@launch
                }

                val result = if (currentPost.likedByMe) PostNetworkRepository().unlike(postId = post.id) else PostNetworkRepository().like(postId = post.id)
                result.fold(
                    onSuccess = { updated ->
                        if (!com.maodouchat.security.BackgroundSessionGate.mayContinue(
                            expectedUserId = likeOwnerUserId,
                        )
                        ) {
                            return@fold
                        }
                        if (loadGeneration == generation) {
                            _uiState.update { state ->
                                state.copy(
                                    posts = ExplorePostReplacePolicy.replace(state.posts, updated.id, updated),
                                    updatingPostIds = state.updatingPostIds - post.id
                                )
                            }
                        }
                    },
                    onFailure = { error ->
                        if (loadGeneration == generation && com.maodouchat.session.CurrentSession.snapshot().userId == likeOwnerUserId) {
                            _uiState.update { state ->
                                state.copy(
                                    posts = ExplorePostReplacePolicy.replace(state.posts, post.id, currentPost),
                                    updatingPostIds = state.updatingPostIds - post.id,
                                    errorMessage = error.message ?: text(R.string.explore_like_failed)
                                )
                            }
                        }
                    }
                )
            } catch (error: kotlinx.coroutines.CancellationException) {
                if (loadGeneration == generation) {
                    _uiState.update { state ->
                        state.copy(
                            posts = ExplorePostReplacePolicy.replace(state.posts, post.id, currentPost),
                            updatingPostIds = state.updatingPostIds - post.id
                        )
                    }
                }
                throw error
            }
        }
    }
}
