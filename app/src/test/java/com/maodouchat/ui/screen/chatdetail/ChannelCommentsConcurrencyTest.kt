package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.network.api.ChannelPostCommentApi
import com.maodouchat.network.api.ChannelPostCommentDto
import com.maodouchat.network.api.ChannelPostCommentError
import com.maodouchat.network.api.ChannelPostCommentOutcome
import com.maodouchat.network.api.ChannelPostCommentPage
import com.maodouchat.network.api.CreatedChannelPostComment
import com.maodouchat.network.api.DeletedChannelPostComment
import com.maodouchat.network.api.UpdatedChannelPostComment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChannelCommentsConcurrencyTest {

    private class ScriptedCommentApi(
        var onList: suspend (before: Long?, beforeId: String?) -> ChannelPostCommentOutcome<ChannelPostCommentPage> = { _, _ ->
            ChannelPostCommentOutcome.Success(ChannelPostCommentPage(emptyList(), hasMore = false, total = 0L))
        },
        var onPost: suspend (text: String) -> ChannelPostCommentOutcome<CreatedChannelPostComment> = {
            ChannelPostCommentOutcome.Success(CreatedChannelPostComment("cmt_new", 3000L))
        },
        var onUpdate: suspend (commentId: String, text: String) -> ChannelPostCommentOutcome<UpdatedChannelPostComment> = { id, _ ->
            ChannelPostCommentOutcome.Success(UpdatedChannelPostComment(id, 4000L))
        },
        var onDelete: suspend (commentId: String) -> ChannelPostCommentOutcome<DeletedChannelPostComment> = { id ->
            ChannelPostCommentOutcome.Success(DeletedChannelPostComment(id, deleted = true))
        },
    ) : ChannelPostCommentApi {
        var listCallCount = 0
        var postCallCount = 0
        var updateCallCount = 0
        var deleteCallCount = 0

        override suspend fun listComments(
            token: String,
            channelId: String,
            postId: String,
            limit: Int,
            before: Long?,
            beforeId: String?,
        ): ChannelPostCommentOutcome<ChannelPostCommentPage> {
            listCallCount++
            return onList(before, beforeId)
        }

        override suspend fun postComment(
            token: String,
            channelId: String,
            postId: String,
            text: String,
        ): ChannelPostCommentOutcome<CreatedChannelPostComment> {
            postCallCount++
            return onPost(text)
        }

        override suspend fun updateComment(
            token: String,
            channelId: String,
            postId: String,
            commentId: String,
            text: String,
        ): ChannelPostCommentOutcome<UpdatedChannelPostComment> {
            updateCallCount++
            return onUpdate(commentId, text)
        }

        override suspend fun deleteComment(
            token: String,
            channelId: String,
            postId: String,
            commentId: String,
        ): ChannelPostCommentOutcome<DeletedChannelPostComment> {
            deleteCallCount++
            return onDelete(commentId)
        }
    }

    @Test
    fun `silent refresh is cancelled when create edit or delete runs and cannot revert committed state`() = runTest {
        val original = ChannelPostCommentDto("cmt_1", "me", "Original", 1000L)
        var silentGate = CompletableDeferred<ChannelPostCommentOutcome<ChannelPostCommentPage>>()
        var silentCancelledCount = 0
        var initialCalls = 0
        val warnings = mutableListOf<String>()
        val api = ScriptedCommentApi(
            onList = { before, _ ->
                if (before == null && initialCalls == 0) {
                    initialCalls++
                    ChannelPostCommentOutcome.Success(ChannelPostCommentPage(listOf(original), hasMore = false, total = 1L))
                } else {
                    try {
                        silentGate.await()
                    } catch (cancel: CancellationException) {
                        silentCancelledCount++
                        throw cancel
                    }
                }
            },
        )
        val controller = ChannelCommentsController(
            channelId = "ch_1",
            postId = "post_1",
            currentUserId = "me",
            api = api,
            tokenProvider = { "tok" },
            scope = this,
            logWarn = { warnings += it },
        )
        controller.loadInitial()
        runCurrent()

        // Race 1: create wins over stale silent refresh
        controller.onExternalChannelComment("ch_1")
        runCurrent()
        controller.onDraftChange("Created")
        controller.submit()
        runCurrent()
        silentGate.complete(ChannelPostCommentOutcome.Success(ChannelPostCommentPage(listOf(original), false, total = 1L)))
        runCurrent()
        assertEquals(1, silentCancelledCount)
        assertEquals(listOf("cmt_new", "cmt_1"), controller.state.value.comments.map { it.id })
        assertEquals(2L, controller.state.value.total)

        // Race 2: edit wins over stale silent refresh
        silentGate = CompletableDeferred()
        controller.onExternalChannelComment("ch_1")
        runCurrent()
        controller.startEdit("cmt_1", "Original")
        controller.submitEdit("Edited")
        runCurrent()
        silentGate.complete(ChannelPostCommentOutcome.Failure(ChannelPostCommentError.Network(500, "stale")))
        runCurrent()
        assertEquals(2, silentCancelledCount)
        assertEquals("Edited", controller.state.value.comments.last().text)
        assertNull(controller.state.value.silentRefreshError)
        assertTrue(warnings.isEmpty())

        // Race 3: delete wins over stale silent refresh
        silentGate = CompletableDeferred()
        controller.onExternalChannelComment("ch_1")
        runCurrent()
        controller.deleteComment("cmt_1")
        runCurrent()
        silentGate.complete(ChannelPostCommentOutcome.Success(ChannelPostCommentPage(listOf(original), false, total = 5L)))
        runCurrent()
        assertEquals(3, silentCancelledCount)
        assertEquals(listOf("cmt_new"), controller.state.value.comments.map { it.id })
        assertEquals(1L, controller.state.value.total)
    }

    @Test
    fun `loadMore cancels in-flight silent refresh and blocks duplicate requests`() = runTest {
        val c2 = ChannelPostCommentDto("cmt_2", "u2", "Newer", 2000L)
        val c1 = ChannelPostCommentDto("cmt_1", "u1", "Older", 1000L)
        val silentGate = CompletableDeferred<ChannelPostCommentOutcome<ChannelPostCommentPage>>()
        val loadMoreGate = CompletableDeferred<ChannelPostCommentOutcome<ChannelPostCommentPage>>()
        var silentCancelled = false
        var page1Calls = 0
        val api = ScriptedCommentApi(
            onList = { before, _ ->
                if (before == null) {
                    page1Calls++
                    if (page1Calls == 1) {
                        ChannelPostCommentOutcome.Success(ChannelPostCommentPage(listOf(c2), hasMore = true, total = 2L))
                    } else {
                        try {
                            silentGate.await()
                        } catch (cancel: CancellationException) {
                            silentCancelled = true
                            throw cancel
                        }
                    }
                } else {
                    loadMoreGate.await()
                }
            }
        )
        val controller = ChannelCommentsController(
            channelId = "ch_1",
            postId = "post_1",
            currentUserId = "me",
            api = api,
            tokenProvider = { "tok" },
            scope = this,
        )
        controller.loadInitial()
        runCurrent()
        assertEquals(1, api.listCallCount)

        controller.onExternalChannelComment("ch_1")
        controller.onExternalChannelComment("ch_1")
        runCurrent()
        assertEquals(2, api.listCallCount)

        controller.loadMore()
        controller.loadMore()
        controller.onExternalChannelComment("ch_1")
        runCurrent()
        assertTrue(silentCancelled)
        assertEquals(3, api.listCallCount)

        loadMoreGate.complete(ChannelPostCommentOutcome.Success(ChannelPostCommentPage(listOf(c1), hasMore = false, total = 2L)))
        runCurrent()
        assertEquals(listOf("cmt_2", "cmt_1"), controller.state.value.comments.map { it.id })
        assertFalse(controller.state.value.isLoadingMore)
        assertFalse(controller.state.value.hasMore)
    }

    @Test
    fun `delete is blocked for the comment currently undergoing an edit submit`() = runTest {
        val c1 = ChannelPostCommentDto("cmt_1", "me", "Original", 1000L)
        val updateGate = CompletableDeferred<ChannelPostCommentOutcome<UpdatedChannelPostComment>>()
        val api = ScriptedCommentApi(
            onList = { _, _ ->
                ChannelPostCommentOutcome.Success(ChannelPostCommentPage(listOf(c1), hasMore = false, total = 1L))
            },
            onUpdate = { _, _ -> updateGate.await() },
        )
        val controller = ChannelCommentsController(
            channelId = "ch_1",
            postId = "post_1",
            currentUserId = "me",
            api = api,
            tokenProvider = { "tok" },
            scope = this,
        )
        controller.loadInitial()
        runCurrent()
        controller.startEdit("cmt_1", "Original")
        controller.submitEdit("Updating")
        runCurrent()
        assertTrue(controller.state.value.isSubmitting)

        controller.deleteComment("cmt_1")
        runCurrent()
        assertEquals(0, api.deleteCallCount)
        assertNull(controller.state.value.deletingCommentId)

        updateGate.complete(ChannelPostCommentOutcome.Success(UpdatedChannelPostComment("cmt_1", 5000L)))
        runCurrent()
        assertEquals("Updating", controller.state.value.comments.single().text)
        assertFalse(controller.state.value.isSubmitting)
        assertFalse(controller.state.value.isEditing)
    }

    @Test
    fun `dispose clears in-flight flags so controller is never stuck`() = runTest {
        val listGate = CompletableDeferred<ChannelPostCommentOutcome<ChannelPostCommentPage>>()
        val postGate = CompletableDeferred<ChannelPostCommentOutcome<CreatedChannelPostComment>>()
        val deleteGate = CompletableDeferred<ChannelPostCommentOutcome<DeletedChannelPostComment>>()
        val api = ScriptedCommentApi(
            onList = { _, _ -> listGate.await() },
            onPost = { postGate.await() },
            onDelete = { deleteGate.await() },
        )
        val controller = ChannelCommentsController(
            channelId = "ch_1",
            postId = "post_1",
            currentUserId = "me",
            api = api,
            tokenProvider = { "tok" },
            scope = this,
        )
        controller.loadInitial()
        controller.onDraftChange("Hello")
        controller.submit()
        controller.deleteComment("cmt_1")
        runCurrent()

        assertTrue(controller.state.value.isLoadingInitial)
        assertTrue(controller.state.value.isSubmitting)
        assertEquals("cmt_1", controller.state.value.deletingCommentId)

        controller.dispose()
        runCurrent()

        val state = controller.state.value
        assertFalse(state.isLoadingInitial)
        assertFalse(state.isLoadingMore)
        assertFalse(state.isSubmitting)
        assertNull(state.deletingCommentId)
        assertTrue(api.listCallCount == 1)
    }

    @Test
    fun `synchronous unconfined completion does not leave active load stuck`() = runTest(UnconfinedTestDispatcher()) {
        val c1 = ChannelPostCommentDto("cmt_1", "u1", "First", 1000L)
        val c2 = ChannelPostCommentDto("cmt_2", "u2", "Second", 2000L)
        var call = 0
        val api = ScriptedCommentApi(
            onList = { _, _ ->
                call++
                if (call == 1) {
                    ChannelPostCommentOutcome.Success(ChannelPostCommentPage(listOf(c1), hasMore = false, total = 1L))
                } else {
                    ChannelPostCommentOutcome.Success(ChannelPostCommentPage(listOf(c2, c1), hasMore = false, total = 2L))
                }
            }
        )
        val controller = ChannelCommentsController(
            channelId = "ch_1",
            postId = "post_1",
            currentUserId = "me",
            api = api,
            tokenProvider = { "tok" },
            scope = this,
        )
        controller.loadInitial()
        controller.onExternalChannelComment("ch_1")

        assertEquals(2, api.listCallCount)
        assertEquals(listOf("cmt_2", "cmt_1"), controller.state.value.comments.map { it.id })
        assertEquals(2L, controller.state.value.total)
    }
}
