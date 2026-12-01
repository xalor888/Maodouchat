package com.maodouchat.ui.screen.explore

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.PostDto
import com.maodouchat.core.model.UserDto
import com.maodouchat.domain.messaging.SessionSnapshot
import com.maodouchat.session.CurrentSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AuthorProfileRefreshTest {

    private val author = UserDto(id = "author-1", name = "Ada")
    private var commentCount = 1

    private val post
        get() = PostDto(
            id = "post-1",
            author = author,
            content = "hello",
            createdAt = 1L,
            commentCount = commentCount,
        )

    @Test
    fun foregroundRefreshReplacesStaleCommentCountWithoutClearingAuthorPage() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        CurrentSession.override = { SessionSnapshot("owner-token", "owner-1") }
        val application = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = AuthorProfileViewModel(
            application = application,
            loadAuthor = { Result.success(author) },
            loadBlockedUserIds = { Result.success(emptyList()) },
            loadPosts = { _, _, _, _ -> Result.success(listOf(post)) },
        )

        viewModel.load(author.id)
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.posts.single().commentCount)

        commentCount = 0
        viewModel.refreshOnForeground(author.id)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(0, state.posts.single().commentCount)
        assertTrue(state.author != null)
        assertEquals(false, state.isLoading)
    }

    /**
     * 首屏还没落地（列表为空）时，前台刷新必须 no-op：
     * 不能在空列表上把 hasMore 从 true 改写成 false，也不能和首屏 load 抢 loadJob。
     */
    @Test
    fun refreshIsNoOpWhileFirstPageHasNotLandedOrListIsEmpty() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        CurrentSession.override = { SessionSnapshot("owner-token", "owner-1") }
        val application = ApplicationProvider.getApplicationContext<Application>()
        val firstPageGate = CompletableDeferred<Unit>()
        var postsCalls = 0
        val viewModel = AuthorProfileViewModel(
            application = application,
            loadAuthor = { Result.success(author) },
            loadBlockedUserIds = { Result.success(emptyList()) },
            loadPosts = { _, _, _, _ ->
                postsCalls++
                if (postsCalls == 1) {
                    firstPageGate.await()
                    Result.success(listOf(post))
                } else {
                    Result.success(emptyList())
                }
            },
        )

        viewModel.load(author.id)
        advanceUntilIdle()
        assertTrue("首屏未完成时必须仍处于加载态", viewModel.uiState.value.isLoading)

        // 首屏还挂着：刷新必须被 isLoading 守卫挡住，不能取消首屏的 loadJob。
        viewModel.refreshOnForeground(author.id)
        advanceUntilIdle()
        assertEquals("首屏被取消/被抢走 → 不会再有第二次请求", 1, postsCalls)

        firstPageGate.complete(Unit)
        advanceUntilIdle()
        val landed = viewModel.uiState.value
        assertEquals(listOf("post-1"), landed.posts.map { it.id })
        // 1 < AUTHOR_PAGE_SIZE：一页拉完即无更多，这个字段在这里本就该是 false。
        assertEquals(false, landed.hasMore)
    }

    /**
     * 首屏失败后的空列表（`errorMessage` 已展示、`isLoading` 已为 false）：
     * 一条前台刷新必须 no-op——不能额外发请求、不能把 `hasMore` 从 true 改写成 false、
     * 也不能抹掉错误提示。
     */
    @Test
    fun refreshOnEmptyListAfterFailedFirstPageIsNoOp() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        CurrentSession.override = { SessionSnapshot("owner-token", "owner-1") }
        val application = ApplicationProvider.getApplicationContext<Application>()
        var postsCalls = 0
        val viewModel = AuthorProfileViewModel(
            application = application,
            loadAuthor = { Result.success(author) },
            loadBlockedUserIds = { Result.success(emptyList()) },
            loadPosts = { _, _, _, _ ->
                postsCalls++
                Result.failure(IllegalStateException("boom"))
            },
        )

        viewModel.load(author.id)
        advanceUntilIdle()
        val failed = viewModel.uiState.value
        assertTrue(failed.posts.isEmpty())
        assertEquals(false, failed.isLoading)
        assertEquals("boom", failed.errorMessage)
        assertEquals(true, failed.hasMore)

        viewModel.refreshOnForeground(author.id)
        advanceUntilIdle()

        assertEquals("空列表时刷新必须 no-op，不额外发请求", 1, postsCalls)
        assertEquals("hasMore 不得因空首页被改写", true, viewModel.uiState.value.hasMore)
        assertEquals("既有错误提示不得被静默刷新抹掉", "boom", viewModel.uiState.value.errorMessage)
    }

    /**
     * 刷新时首页返回空：不能把 `hasMore` 从 true 截断成 false。
     * 这是「已翻页加载的更旧动态还在本地」的场景——服务端首页为空多半是过滤/时序差异，
     * 直接按 `posts.size >= 40` 算会把用户已经滚出来的历史判成「没有更多了」。
     */
    @Test
    fun refreshDoesNotTruncateHasMoreWhenOlderPagesAreStillLoaded() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        CurrentSession.override = { SessionSnapshot("owner-token", "owner-1") }
        val application = ApplicationProvider.getApplicationContext<Application>()
        var firstPage = List(40) { post.copy(id = "page1-$it", createdAt = 100L - it) }
        val olderPage = List(40) { post.copy(id = "older-$it", createdAt = 10L - it) }
        val viewModel = AuthorProfileViewModel(
            application = application,
            loadAuthor = { Result.success(author) },
            loadBlockedUserIds = { Result.success(emptyList()) },
            loadPosts = { _, before, _, _ ->
                if (before == null) Result.success(firstPage) else Result.success(olderPage)
            },
        )

        viewModel.load(author.id)
        advanceUntilIdle()
        assertEquals(40, viewModel.uiState.value.posts.size)
        assertEquals(true, viewModel.uiState.value.hasMore)

        viewModel.loadMore(author.id)
        advanceUntilIdle()
        assertEquals(80, viewModel.uiState.value.posts.size)
        assertEquals(true, viewModel.uiState.value.hasMore)

        // 首页刷新返回空（例如作者暂时没有可见的新动态）。
        firstPage = emptyList()
        viewModel.refreshOnForeground(author.id)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("已加载的更旧动态不得被丢掉", 80, state.posts.size)
        assertTrue("首页为空但列表非空，hasMore 必须保持", state.hasMore)
    }

    /**
     * 翻页进行中触发前台刷新：旧翻页结果不得覆盖刷新结果，
     * 也不得把 isLoadingMore 永久卡住（否则 loadMore() 入口守卫会一直提前返回）。
     */
    @Test
    fun refreshDuringLoadMoreDropsStalePageAndReleasesLoadingMore() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        CurrentSession.override = { SessionSnapshot("owner-token", "owner-1") }
        val application = ApplicationProvider.getApplicationContext<Application>()
        val pageGate = CompletableDeferred<Unit>()
        var refreshCount = 1
        var postsCalls = 0
        val viewModel = AuthorProfileViewModel(
            application = application,
            loadAuthor = { Result.success(author) },
            loadBlockedUserIds = { Result.success(emptyList()) },
            loadPosts = { _, before, _, _ ->
                postsCalls++
                when {
                    before == null -> Result.success(
                        List(40) { post.copy(id = "post-$it", commentCount = refreshCount) }
                    )
                    else -> {
                        pageGate.await()
                        Result.success(listOf(post.copy(id = "stale-page", content = "stale")))
                    }
                }
            },
        )

        viewModel.load(author.id)
        advanceUntilIdle()
        assertEquals(40, viewModel.uiState.value.posts.size)

        // 先开一条翻页，让它挂在网络请求上。
        viewModel.loadMore(author.id)
        advanceUntilIdle()
        assertTrue("翻页请求应已开始", viewModel.uiState.value.isLoadingMore)
        assertEquals(2, postsCalls)

        // 翻页未回时刷新：抬高世代，旧翻页结果必须作废。
        refreshCount = 0
        viewModel.refreshOnForeground(author.id)
        advanceUntilIdle()
        assertEquals(0, viewModel.uiState.value.posts.first().commentCount)

        // 旧翻页返回：不得覆盖刷新结果。
        pageGate.complete(Unit)
        advanceUntilIdle()
        val state = viewModel.uiState.value
        assertTrue("过期的翻页结果不得混入列表", state.posts.none { it.id == "stale-page" })
        assertEquals(0, state.posts.first().commentCount)
        assertEquals("isLoadingMore 必须被旧的翻页自己释放，不能永久卡住", false, state.isLoadingMore)
    }

    @After
    fun tearDown() {
        CurrentSession.override = null
        Dispatchers.resetMain()
    }
}
