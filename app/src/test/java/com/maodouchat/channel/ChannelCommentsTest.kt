package com.maodouchat.channel

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.network.api.ChannelPostCommentApi
import com.maodouchat.network.api.ChannelPostCommentApiClient
import com.maodouchat.network.api.ChannelPostCommentDto
import com.maodouchat.network.api.ChannelPostCommentError
import com.maodouchat.network.api.ChannelPostCommentOutcome
import com.maodouchat.network.api.ChannelPostCommentPage
import com.maodouchat.network.api.CreatedChannelPostComment
import com.maodouchat.ui.screen.chatdetail.ChannelCommentInputError
import com.maodouchat.ui.screen.chatdetail.ChannelCommentsController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class ChannelCommentsTest {

    private data class ListCall(
        val token: String,
        val channelId: String,
        val postId: String,
        val limit: Int,
        val before: Long?,
        val beforeId: String?,
    )

    private data class PostCall(
        val token: String,
        val channelId: String,
        val postId: String,
        val text: String,
    )

    private class FakeChannelPostCommentApi(
        var onList: suspend (ListCall) -> ChannelPostCommentOutcome<ChannelPostCommentPage> = {
            ChannelPostCommentOutcome.Success(ChannelPostCommentPage(emptyList(), hasMore = false))
        },
        var onPost: suspend (PostCall) -> ChannelPostCommentOutcome<CreatedChannelPostComment> = {
            ChannelPostCommentOutcome.Success(CreatedChannelPostComment("cmt_new", 3000L))
        },
    ) : ChannelPostCommentApi {
        val listCalls = mutableListOf<ListCall>()
        val postCalls = mutableListOf<PostCall>()

        override suspend fun listComments(
            token: String,
            channelId: String,
            postId: String,
            limit: Int,
            before: Long?,
            beforeId: String?,
        ): ChannelPostCommentOutcome<ChannelPostCommentPage> {
            val call = ListCall(token, channelId, postId, limit, before, beforeId)
            listCalls += call
            return onList(call)
        }

        override suspend fun postComment(
            token: String,
            channelId: String,
            postId: String,
            text: String,
        ): ChannelPostCommentOutcome<CreatedChannelPostComment> {
            val call = PostCall(token, channelId, postId, text)
            postCalls += call
            return onPost(call)
        }
    }

    @Test
    fun `initial load populates comments and empty state`() = runTest {
        val c1 = ChannelPostCommentDto("cmt_1", "u_1", "First comment", 2000L)
        val c2 = ChannelPostCommentDto("cmt_2", "u_2", "Second comment", 1000L)
        val api = FakeChannelPostCommentApi(
            onList = {
                ChannelPostCommentOutcome.Success(
                    ChannelPostCommentPage(comments = listOf(c1, c2), hasMore = false)
                )
            }
        )
        val controller = ChannelCommentsController(
            channelId = "ch_1",
            postId = "post_1",
            currentUserId = "me",
            api = api,
            tokenProvider = { "tok_1" },
            scope = this,
        )

        controller.loadInitial()
        runCurrent()

        val state = controller.state.value
        assertFalse(state.isLoadingInitial)
        assertNull(state.error)
        assertFalse(state.hasMore)
        assertFalse(state.isEmpty)
        assertEquals(listOf(c1, c2), state.comments)
        assertEquals(1, api.listCalls.size)
        assertNull(api.listCalls.single().before)
        assertNull(api.listCalls.single().beforeId)

        // Now verify empty response sets isEmpty = true
        api.onList = {
            ChannelPostCommentOutcome.Success(ChannelPostCommentPage(emptyList(), hasMore = false))
        }
        controller.loadInitial()
        runCurrent()
        assertTrue(controller.state.value.isEmpty)
    }

    @Test
    fun `loadMore appends next page with cursor and deduplicates items`() = runTest {
        val c1 = ChannelPostCommentDto("cmt_3", "u_1", "Newest", 3000L)
        val c2 = ChannelPostCommentDto("cmt_2", "u_2", "Middle", 2000L)
        val c3 = ChannelPostCommentDto("cmt_1", "u_3", "Oldest", 1000L)
        val api = FakeChannelPostCommentApi(
            onList = { call ->
                if (call.before == null) {
                    ChannelPostCommentOutcome.Success(
                        ChannelPostCommentPage(listOf(c1, c2), hasMore = true)
                    )
                } else {
                    // Return duplicate c2 plus new c3 to verify dedup
                    ChannelPostCommentOutcome.Success(
                        ChannelPostCommentPage(listOf(c2, c3), hasMore = false)
                    )
                }
            }
        )
        val controller = ChannelCommentsController(
            channelId = "ch_1",
            postId = "post_1",
            currentUserId = "me",
            api = api,
            tokenProvider = { "tok_1" },
            scope = this,
            pageSize = 2,
        )

        controller.loadInitial()
        runCurrent()
        assertTrue(controller.state.value.hasMore)

        controller.loadMore()
        runCurrent()

        val state = controller.state.value
        assertFalse(state.isLoadingMore)
        assertFalse(state.hasMore)
        assertEquals(listOf(c1, c2, c3), state.comments)
        assertEquals(2, api.listCalls.size)
        assertEquals(2000L, api.listCalls[1].before)
        assertEquals("cmt_2", api.listCalls[1].beforeId)
    }

    @Test
    fun `post comment success prepends confirmed item and clears draft`() = runTest {
        val existing = ChannelPostCommentDto("cmt_old", "u_2", "Existing", 1000L)
        val api = FakeChannelPostCommentApi(
            onList = {
                ChannelPostCommentOutcome.Success(
                    ChannelPostCommentPage(listOf(existing), hasMore = false)
                )
            },
            onPost = {
                ChannelPostCommentOutcome.Success(
                    CreatedChannelPostComment(commentId = "cmt_new", createdAt = 5000L)
                )
            },
        )
        val controller = ChannelCommentsController(
            channelId = "ch_1",
            postId = "post_1",
            currentUserId = "me",
            api = api,
            tokenProvider = { "tok_1" },
            scope = this,
        )

        controller.loadInitial()
        runCurrent()

        controller.onDraftChange("  Hello channel  ")
        controller.submit()
        runCurrent()

        val state = controller.state.value
        assertEquals("", state.draft)
        assertFalse(state.isSubmitting)
        assertNull(state.submitError)
        assertNull(state.inputError)
        assertEquals("Hello channel", api.postCalls.single().text)
        assertEquals(2, state.comments.size)
        assertEquals(
            ChannelPostCommentDto("cmt_new", "me", "Hello channel", 5000L),
            state.comments.first(),
        )
        assertEquals(existing, state.comments[1])
        // Strategy check: no redundant reload request after POST 201
        assertEquals(1, api.listCalls.size)
    }

    @Test
    fun `post comment failure keeps draft and exposes submit error`() = runTest {
        val existing = ChannelPostCommentDto("cmt_old", "u_2", "Existing", 1000L)
        val api = FakeChannelPostCommentApi(
            onList = {
                ChannelPostCommentOutcome.Success(
                    ChannelPostCommentPage(listOf(existing), hasMore = false)
                )
            },
            onPost = {
                ChannelPostCommentOutcome.Failure(
                    ChannelPostCommentError.RateLimited(retryAfterSeconds = 12L, serverMessage = "too fast")
                )
            },
        )
        val controller = ChannelCommentsController(
            channelId = "ch_1",
            postId = "post_1",
            currentUserId = "me",
            api = api,
            tokenProvider = { "tok_1" },
            scope = this,
        )

        controller.loadInitial()
        runCurrent()

        controller.onDraftChange("Keep me")
        controller.submit()
        runCurrent()

        val state = controller.state.value
        assertEquals("Keep me", state.draft)
        assertFalse(state.isSubmitting)
        assertTrue(state.submitError is ChannelPostCommentError.RateLimited)
        assertEquals(12L, (state.submitError as ChannelPostCommentError.RateLimited).retryAfterSeconds)
        assertEquals(listOf(existing), state.comments)
    }

    @Test
    fun `blank and overlong text are rejected without calling api`() = runTest {
        val api = FakeChannelPostCommentApi()
        val controller = ChannelCommentsController(
            channelId = "ch_1",
            postId = "post_1",
            currentUserId = "me",
            api = api,
            tokenProvider = { "tok_1" },
            scope = this,
        )

        controller.onDraftChange("   \n\t  ")
        controller.submit()
        runCurrent()
        assertEquals(ChannelCommentInputError.EMPTY, controller.state.value.inputError)
        assertEquals(0, api.postCalls.size)

        controller.onDraftChange("a".repeat(ChannelPostCommentApiClient.MAX_COMMENT_LENGTH + 1))
        controller.submit()
        runCurrent()
        assertEquals(ChannelCommentInputError.TOO_LONG, controller.state.value.inputError)
        assertEquals(0, api.postCalls.size)
    }

    @Test
    fun `duplicate submit is blocked while request is in flight`() = runTest {
        val pendingPost = CompletableDeferred<ChannelPostCommentOutcome<CreatedChannelPostComment>>()
        val api = FakeChannelPostCommentApi(onPost = { pendingPost.await() })
        val controller = ChannelCommentsController(
            channelId = "ch_1",
            postId = "post_1",
            currentUserId = "me",
            api = api,
            tokenProvider = { "tok_1" },
            scope = this,
        )

        controller.onDraftChange("Once only")
        controller.submit()
        runCurrent()
        assertTrue(controller.state.value.isSubmitting)

        controller.submit()
        runCurrent()
        assertEquals(1, api.postCalls.size)

        pendingPost.complete(
            ChannelPostCommentOutcome.Success(CreatedChannelPostComment("cmt_1", 100L))
        )
        runCurrent()
        assertFalse(controller.state.value.isSubmitting)
        assertEquals("", controller.state.value.draft)
    }

    @Test
    fun `error code mapping handles server contract codes and network failure`() {
        val memberErr = ChannelPostCommentApiClient.mapFailure(
            ApiException(ApiFailureKind.HTTP, statusCode = 403, serverCode = "DISCUSSION_GROUP_MEMBER_REQUIRED")
        )
        assertTrue(memberErr is ChannelPostCommentError.DiscussionGroupMemberRequired)

        val notBoundErr = ChannelPostCommentApiClient.mapFailure(
            ApiException(ApiFailureKind.HTTP, statusCode = 409, serverCode = "DISCUSSION_GROUP_NOT_BOUND")
        )
        assertTrue(notBoundErr is ChannelPostCommentError.DiscussionGroupNotBound)

        val rateErr = ChannelPostCommentApiClient.mapFailure(
            ApiException(
                ApiFailureKind.HTTP,
                statusCode = 429,
                serverCode = "RATE_LIMITED",
                retryAfterSeconds = 30L,
            )
        )
        assertTrue(rateErr is ChannelPostCommentError.RateLimited)
        assertEquals(30L, (rateErr as ChannelPostCommentError.RateLimited).retryAfterSeconds)

        val postMissingErr = ChannelPostCommentApiClient.mapFailure(
            ApiException(ApiFailureKind.HTTP, statusCode = 404, serverCode = "POST_NOT_FOUND")
        )
        assertTrue(postMissingErr is ChannelPostCommentError.PostNotFound)

        val channelMissingErr = ChannelPostCommentApiClient.mapFailure(
            ApiException(ApiFailureKind.HTTP, statusCode = 404, serverCode = "CHANNEL_NOT_FOUND")
        )
        assertTrue(channelMissingErr is ChannelPostCommentError.ChannelNotFound)

        val notChannelErr = ChannelPostCommentApiClient.mapFailure(
            ApiException(ApiFailureKind.HTTP, statusCode = 400, serverCode = "NOT_A_CHANNEL")
        )
        assertTrue(notChannelErr is ChannelPostCommentError.NotAChannel)

        val invalidErr = ChannelPostCommentApiClient.mapFailure(
            ApiException(ApiFailureKind.HTTP, statusCode = 400, serverCode = "INVALID_COMMENT")
        )
        assertTrue(invalidErr is ChannelPostCommentError.InvalidComment)

        val netErr = ChannelPostCommentApiClient.mapFailure(IOException("offline"))
        assertTrue(netErr is ChannelPostCommentError.Network)
    }

    @Test
    fun `initial load failure flags access blocked for member and discussion group errors`() = runTest {
        val api = FakeChannelPostCommentApi(
            onList = {
                ChannelPostCommentOutcome.Failure(ChannelPostCommentError.DiscussionGroupMemberRequired())
            }
        )
        val controller = ChannelCommentsController(
            channelId = "ch_1",
            postId = "post_1",
            currentUserId = "me",
            api = api,
            tokenProvider = { "tok_1" },
            scope = this,
        )

        controller.loadInitial()
        runCurrent()
        assertTrue(controller.state.value.error is ChannelPostCommentError.DiscussionGroupMemberRequired)
        assertTrue(controller.state.value.isAccessBlocked)

        api.onList = {
            ChannelPostCommentOutcome.Failure(ChannelPostCommentError.DiscussionGroupNotBound())
        }
        controller.retry()
        runCurrent()
        assertTrue(controller.state.value.error is ChannelPostCommentError.DiscussionGroupNotBound)
        assertTrue(controller.state.value.isAccessBlocked)
    }

    @Test
    fun `stale initial load response is discarded when newer load starts`() = runTest {
        val firstLoad = CompletableDeferred<ChannelPostCommentOutcome<ChannelPostCommentPage>>()
        val secondLoad = CompletableDeferred<ChannelPostCommentOutcome<ChannelPostCommentPage>>()
        var callCount = 0
        val api = FakeChannelPostCommentApi(
            onList = {
                callCount++
                if (callCount == 1) firstLoad.await() else secondLoad.await()
            }
        )
        val controller = ChannelCommentsController(
            channelId = "ch_1",
            postId = "post_1",
            currentUserId = "me",
            api = api,
            tokenProvider = { "tok_1" },
            scope = this,
        )

        controller.loadInitial()
        runCurrent()
        controller.loadInitial()
        runCurrent()

        val fresh = ChannelPostCommentDto("cmt_fresh", "u_1", "Fresh", 5000L)
        secondLoad.complete(ChannelPostCommentOutcome.Success(ChannelPostCommentPage(listOf(fresh), false)))
        runCurrent()

        val stale = ChannelPostCommentDto("cmt_stale", "u_2", "Stale", 1000L)
        firstLoad.complete(ChannelPostCommentOutcome.Success(ChannelPostCommentPage(listOf(stale), false)))
        runCurrent()

        assertEquals(listOf(fresh), controller.state.value.comments)
    }

    @Test
    fun `api client builds safe url and rethrows cancellation`() = runTest {
        val captured = mutableListOf<Request>()
        val client = ChannelPostCommentApiClient(
            baseUrl = { "https://example.test/" },
            execute = { req ->
                captured += req
                Result.success("""{"comments":[{"id":"cmt_1","authorId":"u_1","text":"hi","createdAt":42}],"hasMore":true}""")
            },
        )
        val outcome = client.listComments(
            token = "tok_1",
            channelId = "ch/with slash",
            postId = "post?1",
            limit = 20,
            before = 1000L,
            beforeId = "cmt_0",
        )
        assertTrue(outcome is ChannelPostCommentOutcome.Success)
        val page = (outcome as ChannelPostCommentOutcome.Success).value
        assertTrue(page.hasMore)
        assertEquals(1, page.comments.size)
        val url = captured.single().url
        assertEquals(
            listOf("api", "channels", "ch/with slash", "posts", "post?1", "comments"),
            url.pathSegments,
        )
        assertEquals("20", url.queryParameter("limit"))
        assertEquals("1000", url.queryParameter("before"))
        assertEquals("cmt_0", url.queryParameter("beforeId"))

        val cancellingClient = ChannelPostCommentApiClient(
            baseUrl = { "https://example.test" },
            execute = { throw CancellationException("cancelled") },
        )
        var cancelled = false
        try {
            cancellingClient.listComments("tok", "ch_1", "post_1")
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
    }
}
