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
import com.maodouchat.network.api.DeletedChannelPostComment
import com.maodouchat.network.api.UpdatedChannelPostComment
import com.maodouchat.sync.ChannelCommentEventBus
import com.maodouchat.ui.screen.chatdetail.ChannelCommentInputError
import com.maodouchat.ui.screen.chatdetail.ChannelCommentsController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlin.test.assertFalse
import kotlin.test.assertTrue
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

    private data class UpdateCall(
        val token: String,
        val channelId: String,
        val postId: String,
        val commentId: String,
        val text: String,
    )

    private data class DeleteCall(
        val token: String,
        val channelId: String,
        val postId: String,
        val commentId: String,
    )

    private class FakeChannelPostCommentApi(
        var onList: suspend (ListCall) -> ChannelPostCommentOutcome<ChannelPostCommentPage> = {
            ChannelPostCommentOutcome.Success(ChannelPostCommentPage(emptyList(), hasMore = false))
        },
        var onPost: suspend (PostCall) -> ChannelPostCommentOutcome<CreatedChannelPostComment> = {
            ChannelPostCommentOutcome.Success(CreatedChannelPostComment("cmt_new", 3000L))
        },
        var onUpdate: suspend (UpdateCall) -> ChannelPostCommentOutcome<UpdatedChannelPostComment> = { call ->
            ChannelPostCommentOutcome.Success(UpdatedChannelPostComment(call.commentId, 4000L))
        },
        var onDelete: suspend (DeleteCall) -> ChannelPostCommentOutcome<DeletedChannelPostComment> = { call ->
            ChannelPostCommentOutcome.Success(DeletedChannelPostComment(call.commentId, deleted = true))
        },
    ) : ChannelPostCommentApi {
        val listCalls = mutableListOf<ListCall>()
        val postCalls = mutableListOf<PostCall>()
        val updateCalls = mutableListOf<UpdateCall>()
        val deleteCalls = mutableListOf<DeleteCall>()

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

        override suspend fun updateComment(
            token: String,
            channelId: String,
            postId: String,
            commentId: String,
            text: String,
        ): ChannelPostCommentOutcome<UpdatedChannelPostComment> {
            val call = UpdateCall(token, channelId, postId, commentId, text)
            updateCalls += call
            return onUpdate(call)
        }

        override suspend fun deleteComment(
            token: String,
            channelId: String,
            postId: String,
            commentId: String,
        ): ChannelPostCommentOutcome<DeletedChannelPostComment> {
            val call = DeleteCall(token, channelId, postId, commentId)
            deleteCalls += call
            return onDelete(call)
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

        // 维护模式：Round 277 给所有写请求加了全局拦截，评论增删改都会拿到 503 + MAINTENANCE。
        // 不单独映射就会落进 Network → 界面提示"网络错误"，把"服务器在维护"归因成用户网络问题。
        val maintenanceByCode = ChannelPostCommentApiClient.mapFailure(
            ApiException(ApiFailureKind.HTTP, statusCode = 503, serverCode = "MAINTENANCE")
        )
        assertTrue(maintenanceByCode is ChannelPostCommentError.Maintenance, "MAINTENANCE 码应映射为维护态")
        val maintenanceByStatus = ChannelPostCommentApiClient.mapFailure(
            ApiException(ApiFailureKind.HTTP, statusCode = 503)
        )
        assertTrue(
            maintenanceByStatus is ChannelPostCommentError.Maintenance,
            "即便服务端没给 code，503 也必须映射为维护态而不是网络错误",
        )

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

    @Test
    fun `edit comment succeeds and replaces text in place without changing order`() = runTest {
        val c1 = ChannelPostCommentDto("cmt_1", "other", "First", 3000L)
        val c2 = ChannelPostCommentDto("cmt_2", "me", "Second", 2000L)
        val c3 = ChannelPostCommentDto("cmt_3", "other", "Third", 1000L)
        val api = FakeChannelPostCommentApi(
            onList = {
                ChannelPostCommentOutcome.Success(
                    ChannelPostCommentPage(listOf(c1, c2, c3), hasMore = false)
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
        controller.startEdit(c2.id, c2.text)
        assertTrue(controller.state.value.isEditing)
        assertEquals("cmt_2", controller.state.value.editingCommentId)
        assertEquals("Second", controller.state.value.draft)

        controller.submitEdit("  Updated second  ")
        runCurrent()

        val state = controller.state.value
        assertEquals(1, api.listCalls.size)
        assertEquals(1, api.updateCalls.size)
        assertEquals("cmt_2", api.updateCalls.single().commentId)
        assertEquals("Updated second", api.updateCalls.single().text)
        assertEquals(listOf(c1, c2.copy(text = "Updated second", editedAt = 4000L), c3), state.comments)
        assertFalse(state.isEditing)
        assertNull(state.editingCommentId)
        assertEquals("", state.draft)
        assertFalse(state.isSubmitting)
        assertNull(state.submitError)
    }

    @Test
    fun `edit comment failure keeps editing mode and original comment text`() = runTest {
        val original = ChannelPostCommentDto("cmt_1", "me", "Original text", 2000L)
        val api = FakeChannelPostCommentApi(
            onList = {
                ChannelPostCommentOutcome.Success(ChannelPostCommentPage(listOf(original), hasMore = false))
            },
            onUpdate = {
                ChannelPostCommentOutcome.Failure(ChannelPostCommentError.CommentAuthorRequired("forbidden"))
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
        controller.startEdit(original.id, original.text)
        controller.submitEdit("Attempted edit")
        runCurrent()

        val state = controller.state.value
        assertTrue(state.isEditing)
        assertEquals("cmt_1", state.editingCommentId)
        assertEquals("Attempted edit", state.draft)
        assertEquals(listOf(original), state.comments)
        assertFalse(state.isSubmitting)
        assertTrue(state.submitError is ChannelPostCommentError.CommentAuthorRequired)
    }

    @Test
    fun `edit comment rejects blank and overlong text without calling api`() = runTest {
        val original = ChannelPostCommentDto("cmt_1", "me", "Original", 2000L)
        val api = FakeChannelPostCommentApi(
            onList = {
                ChannelPostCommentOutcome.Success(ChannelPostCommentPage(listOf(original), hasMore = false))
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
        controller.startEdit(original.id, original.text)

        controller.submitEdit("   \n\t  ")
        runCurrent()
        assertEquals(ChannelCommentInputError.EMPTY, controller.state.value.inputError)
        assertTrue(controller.state.value.isEditing)
        assertEquals(0, api.updateCalls.size)

        controller.submitEdit("a".repeat(ChannelPostCommentApiClient.MAX_COMMENT_LENGTH + 1))
        runCurrent()
        assertEquals(ChannelCommentInputError.TOO_LONG, controller.state.value.inputError)
        assertTrue(controller.state.value.isEditing)
        assertEquals(0, api.updateCalls.size)

        controller.cancelEdit()
        assertFalse(controller.state.value.isEditing)
        assertEquals("", controller.state.value.draft)
        assertNull(controller.state.value.inputError)
    }

    @Test
    fun `delete comment succeeds and removes item from list in place`() = runTest {
        val c1 = ChannelPostCommentDto("cmt_1", "other", "First", 3000L)
        val c2 = ChannelPostCommentDto("cmt_2", "me", "Second", 2000L)
        val c3 = ChannelPostCommentDto("cmt_3", "me", "Third", 1000L)
        val api = FakeChannelPostCommentApi(
            onList = {
                ChannelPostCommentOutcome.Success(ChannelPostCommentPage(listOf(c1, c2, c3), hasMore = false))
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
        controller.deleteComment(c2.id)
        runCurrent()

        assertEquals(1, api.listCalls.size)
        assertEquals(1, api.deleteCalls.size)
        assertEquals("cmt_2", api.deleteCalls.single().commentId)
        assertEquals(listOf(c1, c3), controller.state.value.comments)
        assertNull(controller.state.value.deletingCommentId)
        assertNull(controller.state.value.deleteError)

        controller.startEdit(c3.id, c3.text)
        controller.deleteComment(c3.id)
        runCurrent()
        assertEquals(listOf(c1), controller.state.value.comments)
        assertFalse(controller.state.value.isEditing)
        assertEquals("", controller.state.value.draft)
    }

    @Test
    fun `delete comment failure preserves list and exposes error`() = runTest {
        val c1 = ChannelPostCommentDto("cmt_1", "me", "First", 3000L)
        val c2 = ChannelPostCommentDto("cmt_2", "other", "Second", 2000L)
        val api = FakeChannelPostCommentApi(
            onList = {
                ChannelPostCommentOutcome.Success(ChannelPostCommentPage(listOf(c1, c2), hasMore = false))
            },
            onDelete = {
                ChannelPostCommentOutcome.Failure(ChannelPostCommentError.CommentDeleteForbidden("nope"))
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
        controller.deleteComment(c2.id)
        runCurrent()

        val state = controller.state.value
        assertEquals(listOf(c1, c2), state.comments)
        assertNull(state.deletingCommentId)
        assertTrue(state.deleteError is ChannelPostCommentError.CommentDeleteForbidden)
    }

    @Test
    fun `error code mapping handles edit and delete server contract codes`() {
        val authorErr = ChannelPostCommentApiClient.mapFailure(
            ApiException(ApiFailureKind.HTTP, statusCode = 403, serverCode = "COMMENT_AUTHOR_REQUIRED")
        )
        assertTrue(authorErr is ChannelPostCommentError.CommentAuthorRequired)

        val deleteForbiddenErr = ChannelPostCommentApiClient.mapFailure(
            ApiException(ApiFailureKind.HTTP, statusCode = 403, serverCode = "COMMENT_DELETE_FORBIDDEN")
        )
        assertTrue(deleteForbiddenErr is ChannelPostCommentError.CommentDeleteForbidden)

        val commentNotFoundErr = ChannelPostCommentApiClient.mapFailure(
            ApiException(ApiFailureKind.HTTP, statusCode = 404, serverCode = "COMMENT_NOT_FOUND")
        )
        assertTrue(commentNotFoundErr is ChannelPostCommentError.CommentNotFound)
    }

    @Test
    fun `duplicate edit submit and duplicate delete are ignored while in flight`() = runTest {
        val c1 = ChannelPostCommentDto("cmt_1", "me", "One", 2000L)
        val c2 = ChannelPostCommentDto("cmt_2", "me", "Two", 1000L)
        val pendingUpdate = CompletableDeferred<ChannelPostCommentOutcome<UpdatedChannelPostComment>>()
        val pendingDelete = CompletableDeferred<ChannelPostCommentOutcome<DeletedChannelPostComment>>()
        val api = FakeChannelPostCommentApi(
            onList = {
                ChannelPostCommentOutcome.Success(ChannelPostCommentPage(listOf(c1, c2), hasMore = false))
            },
            onUpdate = { pendingUpdate.await() },
            onDelete = { pendingDelete.await() },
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

        controller.startEdit(c1.id, c1.text)
        controller.submitEdit("One updated")
        runCurrent()
        assertTrue(controller.state.value.isSubmitting)

        controller.submitEdit("Second attempt")
        controller.cancelEdit()
        runCurrent()
        assertEquals(1, api.updateCalls.size)
        assertTrue(controller.state.value.isEditing)

        pendingUpdate.complete(ChannelPostCommentOutcome.Success(UpdatedChannelPostComment("cmt_1", 5000L)))
        runCurrent()
        assertFalse(controller.state.value.isSubmitting)
        assertFalse(controller.state.value.isEditing)
        assertEquals("One updated", controller.state.value.comments.first().text)
        assertEquals(5000L, controller.state.value.comments.first().editedAt)

        controller.deleteComment(c1.id)
        runCurrent()
        assertEquals("cmt_1", controller.state.value.deletingCommentId)

        controller.deleteComment(c1.id)
        controller.deleteComment(c2.id)
        runCurrent()
        assertEquals(1, api.deleteCalls.size)

        pendingDelete.complete(ChannelPostCommentOutcome.Success(DeletedChannelPostComment("cmt_1", deleted = true)))
        runCurrent()
        assertNull(controller.state.value.deletingCommentId)
        assertEquals(listOf(c2), controller.state.value.comments)
    }

    @Test
    fun `api client builds safe item url for put and delete and parses responses`() = runTest {
        val captured = mutableListOf<Request>()
        val client = ChannelPostCommentApiClient(
            baseUrl = { "https://example.test/" },
            execute = { req ->
                captured += req
                when (req.method) {
                    "PUT" -> Result.success("""{"ok":true,"commentId":"cmt/1","updatedAt":1234}""")
                    "DELETE" -> Result.success("""{"ok":true,"commentId":"cmt/1","deleted":true}""")
                    else -> error("unexpected method ${req.method}")
                }
            },
        )

        val updated = client.updateComment("tok_1", "ch_1", "post_1", "cmt/1", "  edited  ")
        assertTrue(updated is ChannelPostCommentOutcome.Success)
        assertEquals(1234L, (updated as ChannelPostCommentOutcome.Success).value.updatedAt)

        val deleted = client.deleteComment("tok_1", "ch_1", "post_1", "cmt/1")
        assertTrue(deleted is ChannelPostCommentOutcome.Success)
        assertTrue((deleted as ChannelPostCommentOutcome.Success).value.deleted)

        assertEquals(2, captured.size)
        assertEquals("PUT", captured[0].method)
        assertEquals("DELETE", captured[1].method)
        assertEquals(
            listOf("api", "channels", "ch_1", "posts", "post_1", "comments", "cmt/1"),
            captured[0].url.pathSegments,
        )
        assertEquals(
            listOf("api", "channels", "ch_1", "posts", "post_1", "comments", "cmt/1"),
            captured[1].url.pathSegments,
        )
    }

    @Test
    fun `api client parses editedAt value null and omitted and optional put updatedAt`() = runTest {
        val client = ChannelPostCommentApiClient(
            baseUrl = { "https://example.test" },
            execute = { req ->
                when (req.method) {
                    "GET" -> Result.success(
                        """
                        {
                          "comments": [
                            {"id":"cmt_edited","authorId":"u_1","text":"Edited","createdAt":3000,"editedAt":9001},
                            {"id":"cmt_null","authorId":"u_2","text":"Unedited null","createdAt":2000,"editedAt":null},
                            {"id":"cmt_omitted","authorId":"u_3","text":"Unedited omitted","createdAt":1000}
                          ],
                          "hasMore": false
                        }
                        """.trimIndent()
                    )
                    "PUT" -> Result.success("""{"ok":true,"commentId":"cmt_edited"}""")
                    else -> error("unexpected method ${req.method}")
                }
            },
        )

        val controller = ChannelCommentsController(
            channelId = "ch_1",
            postId = "post_1",
            currentUserId = "u_1",
            api = client,
            tokenProvider = { "tok_1" },
            scope = this,
            nowMs = { 7777L },
        )

        controller.loadInitial()
        runCurrent()

        val loaded = controller.state.value.comments
        assertEquals(3, loaded.size)
        assertEquals(9001L, loaded[0].editedAt)
        assertNull(loaded[1].editedAt)
        assertNull(loaded[2].editedAt)

        val putOutcome = client.updateComment("tok_1", "ch_1", "post_1", "cmt_edited", "New text")
        assertTrue(putOutcome is ChannelPostCommentOutcome.Success)
        assertNull((putOutcome as ChannelPostCommentOutcome.Success).value.updatedAt)

        controller.startEdit("cmt_edited", "Edited")
        controller.submitEdit("New text")
        runCurrent()

        val afterEdit = controller.state.value.comments
        assertEquals("New text", afterEdit[0].text)
        assertEquals(3000L, afterEdit[0].createdAt)
        assertEquals(7777L, afterEdit[0].editedAt)
    }

    @Test
    fun `edit comment updates text and editedAt in place preserving order and createdAt`() = runTest {
        val c1 = ChannelPostCommentDto("cmt_1", "other", "First", createdAt = 3000L, editedAt = null)
        val c2 = ChannelPostCommentDto("cmt_2", "me", "Second", createdAt = 2000L, editedAt = 2500L)
        val c3 = ChannelPostCommentDto("cmt_3", "other", "Third", createdAt = 1000L, editedAt = 1500L)
        val api = FakeChannelPostCommentApi(
            onList = {
                ChannelPostCommentOutcome.Success(ChannelPostCommentPage(listOf(c1, c2, c3), hasMore = false))
            },
            onUpdate = { call ->
                ChannelPostCommentOutcome.Success(UpdatedChannelPostComment(call.commentId, updatedAt = 8888L))
            },
        )
        val controller = ChannelCommentsController(
            channelId = "ch_1",
            postId = "post_1",
            currentUserId = "me",
            api = api,
            tokenProvider = { "tok_1" },
            scope = this,
            nowMs = { 9999L },
        )

        controller.loadInitial()
        runCurrent()

        controller.startEdit(c2.id, c2.text)
        controller.submitEdit("Second revised")
        runCurrent()

        val comments = controller.state.value.comments
        assertEquals(listOf("cmt_1", "cmt_2", "cmt_3"), comments.map { it.id })
        assertEquals(listOf(3000L, 2000L, 1000L), comments.map { it.createdAt })
        assertEquals(listOf(null, 8888L, 1500L), comments.map { it.editedAt })
        assertEquals("Second revised", comments[1].text)
    }

    @Test
    fun `edit comment failure leaves editedAt unchanged for both unedited and previously edited items`() = runTest {
        val unedited = ChannelPostCommentDto("cmt_1", "me", "Unedited", createdAt = 2000L, editedAt = null)
        val edited = ChannelPostCommentDto("cmt_2", "me", "Edited before", createdAt = 1000L, editedAt = 1500L)
        val api = FakeChannelPostCommentApi(
            onList = {
                ChannelPostCommentOutcome.Success(
                    ChannelPostCommentPage(listOf(unedited, edited), hasMore = false)
                )
            },
            onUpdate = {
                ChannelPostCommentOutcome.Failure(ChannelPostCommentError.Network(statusCode = 500, message = "boom"))
            },
        )
        val controller = ChannelCommentsController(
            channelId = "ch_1",
            postId = "post_1",
            currentUserId = "me",
            api = api,
            tokenProvider = { "tok_1" },
            scope = this,
            nowMs = { 9999L },
        )

        controller.loadInitial()
        runCurrent()

        controller.startEdit(unedited.id, unedited.text)
        controller.submitEdit("Failed edit 1")
        runCurrent()
        assertNull(controller.state.value.comments[0].editedAt)
        assertEquals(unedited, controller.state.value.comments[0])

        controller.cancelEdit()
        controller.startEdit(edited.id, edited.text)
        controller.submitEdit("Failed edit 2")
        runCurrent()
        assertEquals(1500L, controller.state.value.comments[1].editedAt)
        assertEquals(edited, controller.state.value.comments[1])
    }

    @Test
    fun `api client parses total when present and defaults to zero when absent`() = runTest {
        val withTotalClient = ChannelPostCommentApiClient(
            baseUrl = { "https://example.test/" },
            execute = {
                Result.success(
                    """{"comments":[{"id":"cmt_1","authorId":"u_1","text":"hi","createdAt":42}],"hasMore":true,"total":12}"""
                )
            },
        )
        val withTotal = withTotalClient.listComments("tok_1", "ch_1", "post_1")
        assertTrue(withTotal is ChannelPostCommentOutcome.Success)
        assertEquals(12L, (withTotal as ChannelPostCommentOutcome.Success).value.total)

        val withoutTotalClient = ChannelPostCommentApiClient(
            baseUrl = { "https://example.test/" },
            execute = {
                Result.success(
                    """{"comments":[{"id":"cmt_1","authorId":"u_1","text":"hi","createdAt":42}],"hasMore":false}"""
                )
            },
        )
        val withoutTotal = withoutTotalClient.listComments("tok_1", "ch_1", "post_1")
        assertTrue(withoutTotal is ChannelPostCommentOutcome.Success)
        assertEquals(0L, (withoutTotal as ChannelPostCommentOutcome.Success).value.total)
    }

    @Test
    fun `loadMore overwrites total with latest server value instead of loaded count`() = runTest {
        val c1 = ChannelPostCommentDto("cmt_3", "u_1", "Newest", 3000L)
        val c2 = ChannelPostCommentDto("cmt_2", "u_2", "Middle", 2000L)
        val c3 = ChannelPostCommentDto("cmt_1", "u_3", "Oldest", 1000L)
        val api = FakeChannelPostCommentApi(
            onList = { call ->
                if (call.before == null) {
                    ChannelPostCommentOutcome.Success(
                        ChannelPostCommentPage(listOf(c1, c2), hasMore = true, total = 10L)
                    )
                } else {
                    ChannelPostCommentOutcome.Success(
                        ChannelPostCommentPage(listOf(c3), hasMore = false, total = 14L)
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
        assertEquals(10L, controller.state.value.total)
        assertEquals(2, controller.state.value.comments.size)

        controller.loadMore()
        runCurrent()
        assertEquals(3, controller.state.value.comments.size)
        assertEquals(14L, controller.state.value.total)
    }

    @Test
    fun `post increments total and delete decrements total in place`() = runTest {
        val c1 = ChannelPostCommentDto("cmt_1", "me", "First", 2000L)
        val api = FakeChannelPostCommentApi(
            onList = {
                ChannelPostCommentOutcome.Success(
                    ChannelPostCommentPage(listOf(c1), hasMore = true, total = 5L)
                )
            },
            onPost = {
                ChannelPostCommentOutcome.Success(
                    CreatedChannelPostComment(commentId = "cmt_new", createdAt = 3000L)
                )
            },
            onDelete = { call ->
                ChannelPostCommentOutcome.Success(
                    DeletedChannelPostComment(commentId = call.commentId, deleted = true)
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
        assertEquals(5L, controller.state.value.total)

        controller.onDraftChange("Hello")
        controller.submit()
        runCurrent()
        assertEquals(6L, controller.state.value.total)
        assertEquals(1, api.listCalls.size)

        controller.deleteComment("cmt_1")
        runCurrent()
        assertEquals(5L, controller.state.value.total)
        assertEquals(1, api.listCalls.size)

        // Deleting failure leaves total unchanged
        api.onDelete = {
            ChannelPostCommentOutcome.Failure(ChannelPostCommentError.CommentDeleteForbidden("nope"))
        }
        controller.deleteComment("cmt_new")
        runCurrent()
        assertEquals(5L, controller.state.value.total)

        // Verify floor at 0 when server previously omitted total
        api.onList = {
            ChannelPostCommentOutcome.Success(
                ChannelPostCommentPage(listOf(c1), hasMore = false, total = 0L)
            )
        }
        api.onDelete = { call ->
            ChannelPostCommentOutcome.Success(
                DeletedChannelPostComment(commentId = call.commentId, deleted = true)
            )
        }
        controller.loadInitial()
        runCurrent()
        assertEquals(0L, controller.state.value.total)

        controller.deleteComment("cmt_1")
        runCurrent()
        assertEquals(0L, controller.state.value.total)
    }

    @Test
    fun `external comment for same channel silently refreshes page 1 and merges by id`() = runTest {
        val c1 = ChannelPostCommentDto("cmt_1", "u_1", "Oldest", 1000L)
        val c2 = ChannelPostCommentDto("cmt_2", "u_2", "Middle", 2000L)
        val c3 = ChannelPostCommentDto("cmt_3", "u_3", "Latest", 3000L)
        val c3Updated = c3.copy(text = "Latest edited", editedAt = 3500L)
        val c4 = ChannelPostCommentDto("cmt_4", "u_4", "Incoming", 4000L)
        val refreshGate = CompletableDeferred<ChannelPostCommentOutcome<ChannelPostCommentPage>>()
        var page1Calls = 0
        val api = FakeChannelPostCommentApi(
            onList = { call ->
                if (call.before == null) {
                    page1Calls++
                    if (page1Calls == 1) {
                        ChannelPostCommentOutcome.Success(
                            ChannelPostCommentPage(listOf(c3, c2), hasMore = true, total = 3L)
                        )
                    } else {
                        refreshGate.await()
                    }
                } else {
                    ChannelPostCommentOutcome.Success(
                        ChannelPostCommentPage(listOf(c1), hasMore = false, total = 3L)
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

        assertEquals("ch_1", controller.state.value.channelId)
        controller.loadInitial()
        runCurrent()
        controller.loadMore()
        runCurrent()
        assertEquals(listOf("cmt_3", "cmt_2", "cmt_1"), controller.state.value.comments.map { it.id })
        assertEquals(3L, controller.state.value.total)
        assertFalse(controller.state.value.hasMore)

        controller.onExternalChannelComment("ch_1")
        runCurrent()
        // While silent refresh is in flight, no loading indicator is raised and rows stay intact.
        assertFalse(controller.state.value.isLoadingInitial)
        assertFalse(controller.state.value.isLoadingMore)
        assertEquals(listOf("cmt_3", "cmt_2", "cmt_1"), controller.state.value.comments.map { it.id })
        assertEquals(3, api.listCalls.size)
        assertNull(api.listCalls.last().before)
        assertNull(api.listCalls.last().beforeId)

        // Duplicate c4 in response and overlapping c3 should deduplicate, keep c2/c1, and use server total/hasMore.
        refreshGate.complete(
            ChannelPostCommentOutcome.Success(
                ChannelPostCommentPage(listOf(c4, c4, c3Updated), hasMore = true, total = 9L)
            )
        )
        runCurrent()

        val state = controller.state.value
        assertEquals(listOf("cmt_4", "cmt_3", "cmt_2", "cmt_1"), state.comments.map { it.id })
        assertEquals("Latest edited", state.comments[1].text)
        assertEquals(9L, state.total)
        assertTrue(state.hasMore)
        assertFalse(state.isLoadingInitial)
        assertFalse(state.isLoadingMore)
        assertNull(state.error)
        assertNull(state.silentRefreshError)
    }

    @Test
    fun `external comment for different or blank channel does not refresh`() = runTest {
        val c1 = ChannelPostCommentDto("cmt_1", "u_1", "First", 1000L)
        val api = FakeChannelPostCommentApi(
            onList = {
                ChannelPostCommentOutcome.Success(
                    ChannelPostCommentPage(listOf(c1), hasMore = false, total = 1L)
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
        assertEquals(1, api.listCalls.size)

        controller.onExternalChannelComment("ch_other")
        controller.onExternalChannelComment("")
        runCurrent()
        assertEquals(1, api.listCalls.size)
    }

    @Test
    fun `external comment skips refresh while editing submitting or deleting`() = runTest {
        val c1 = ChannelPostCommentDto("cmt_1", "me", "Mine", 1000L)
        val postGate = CompletableDeferred<ChannelPostCommentOutcome<CreatedChannelPostComment>>()
        val deleteGate = CompletableDeferred<ChannelPostCommentOutcome<DeletedChannelPostComment>>()
        val api = FakeChannelPostCommentApi(
            onList = {
                ChannelPostCommentOutcome.Success(
                    ChannelPostCommentPage(listOf(c1), hasMore = false, total = 1L)
                )
            },
            onPost = { postGate.await() },
            onDelete = { deleteGate.await() },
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
        assertEquals(1, api.listCalls.size)

        // Editing state
        controller.startEdit("cmt_1", "Mine")
        controller.onExternalChannelComment("ch_1")
        runCurrent()
        assertEquals(1, api.listCalls.size)
        controller.cancelEdit()

        // Submitting state
        controller.onDraftChange("New reply")
        controller.submit()
        runCurrent()
        assertTrue(controller.state.value.isSubmitting)
        controller.onExternalChannelComment("ch_1")
        runCurrent()
        assertEquals(1, api.listCalls.size)
        postGate.complete(ChannelPostCommentOutcome.Success(CreatedChannelPostComment("cmt_2", 2000L)))
        runCurrent()

        // Deleting state
        controller.deleteComment("cmt_1")
        runCurrent()
        assertTrue(controller.state.value.isDeleting)
        controller.onExternalChannelComment("ch_1")
        runCurrent()
        assertEquals(1, api.listCalls.size)
        deleteGate.complete(ChannelPostCommentOutcome.Success(DeletedChannelPostComment("cmt_1", deleted = true)))
        runCurrent()
    }

    @Test
    fun `external comment silent refresh failure preserves current state and logs warning`() = runTest {
        val c1 = ChannelPostCommentDto("cmt_1", "u_1", "First", 1000L)
        val warnings = mutableListOf<String>()
        var calls = 0
        val api = FakeChannelPostCommentApi(
            onList = {
                calls++
                if (calls == 1) {
                    ChannelPostCommentOutcome.Success(
                        ChannelPostCommentPage(listOf(c1), hasMore = true, total = 5L)
                    )
                } else {
                    ChannelPostCommentOutcome.Failure(ChannelPostCommentError.Network(500, "boom"))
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
            logWarn = { warnings += it },
        )

        controller.loadInitial()
        runCurrent()
        controller.onExternalChannelComment("ch_1")
        runCurrent()

        val state = controller.state.value
        assertEquals(listOf(c1), state.comments)
        assertEquals(5L, state.total)
        assertTrue(state.hasMore)
        assertFalse(state.isLoadingInitial)
        assertNull(state.error)
        assertTrue(state.silentRefreshError is ChannelPostCommentError.Network)
        assertEquals(1, warnings.size)
    }

    @Test
    fun `event bus delivers channel hint to controller subscription`() = runTest {
        val c1 = ChannelPostCommentDto("cmt_1", "u_1", "First", 1000L)
        val c2 = ChannelPostCommentDto("cmt_2", "u_2", "Second", 2000L)
        var calls = 0
        val api = FakeChannelPostCommentApi(
            onList = {
                calls++
                if (calls == 1) {
                    ChannelPostCommentOutcome.Success(
                        ChannelPostCommentPage(listOf(c1), hasMore = false, total = 1L)
                    )
                } else {
                    ChannelPostCommentOutcome.Success(
                        ChannelPostCommentPage(listOf(c2, c1), hasMore = false, total = 2L)
                    )
                }
            }
        )
        val controller = ChannelCommentsController(
            channelId = "ch_bus_test",
            postId = "post_1",
            currentUserId = "me",
            api = api,
            tokenProvider = { "tok_1" },
            scope = this,
        )
        controller.loadInitial()
        runCurrent()

        val subJob = launch {
            ChannelCommentEventBus.events.collect { eventChannelId ->
                controller.onExternalChannelComment(eventChannelId)
            }
        }
        runCurrent()

        ChannelCommentEventBus.publish("")
        ChannelCommentEventBus.publish("ch_other")
        ChannelCommentEventBus.publish("ch_bus_test")
        runCurrent()

        assertEquals(2, api.listCalls.size)
        assertEquals(listOf("cmt_2", "cmt_1"), controller.state.value.comments.map { it.id })
        assertEquals(2L, controller.state.value.total)

        subJob.cancel()
        controller.dispose()
    }

    /**
     * `canDelete` 的**向后兼容契约**（B7 收尾）。
     *
     * 客户端 DTO 的缺省值必须是 `false`：旧服务端不返回该字段时，界面**不能**显示删除按钮——
     * 否则用户点下去必然收到 403。这条测试锁住的是"宁可少一个按钮，也不要给一个必然失败的操作"。
     */
    @Test
    fun `comment dto defaults canDelete to false for old servers`() {
        val dto = ChannelPostCommentDto(
            id = "cmt_legacy",
            authorId = "u_1",
            text = "旧服务端没有 canDelete",
            createdAt = 1L,
        )
        assertFalse(dto.canDelete, "缺省必须是 false，避免对旧服务端显示必然 403 的删除入口")
    }

    @Test
    fun `comment dto carries canDelete when the server decides it`() {
        val mine = ChannelPostCommentDto("cmt_1", "u_1", "我自己的评论", 1L, canDelete = true)
        val others = ChannelPostCommentDto("cmt_2", "u_2", "别人的评论", 2L, canDelete = true)
        assertTrue(mine.canDelete)
        assertTrue(others.canDelete, "服务端裁定可删时，他人的评论也应为 true（管理员场景）")
    }
}
