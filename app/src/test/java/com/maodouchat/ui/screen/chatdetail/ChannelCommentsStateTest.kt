package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.network.api.ChannelPostCommentApiClient
import com.maodouchat.network.api.ChannelPostCommentDto
import com.maodouchat.network.api.ChannelPostCommentError
import com.maodouchat.network.api.ChannelPostCommentPage
import com.maodouchat.network.api.CreatedChannelPostComment
import com.maodouchat.network.api.UpdatedChannelPostComment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelCommentsStateTest {

    @Test
    fun `input policy trims validates boundary lengths and gates draft submit`() {
        assertEquals(
            ChannelCommentInputValidation.Invalid(ChannelCommentInputError.EMPTY),
            ChannelCommentsInputPolicy.validate(" \t\n "),
        )
        val max = ChannelPostCommentApiClient.MAX_COMMENT_LENGTH
        val exactMax = "  " + "a".repeat(max) + "  "
        assertEquals(
            ChannelCommentInputValidation.Valid("a".repeat(max)),
            ChannelCommentsInputPolicy.validate(exactMax),
        )
        assertFalse(ChannelCommentsInputPolicy.isOverLimit(exactMax))
        assertEquals(
            ChannelCommentInputValidation.Invalid(ChannelCommentInputError.TOO_LONG),
            ChannelCommentsInputPolicy.validate("a".repeat(max + 1)),
        )
        assertTrue(ChannelCommentsInputPolicy.isOverLimit("a".repeat(max + 1)))

        assertTrue(ChannelCommentsInputPolicy.canSubmitDraft(ChannelCommentsUiState(draft = "ok")))
        assertFalse(ChannelCommentsInputPolicy.canSubmitDraft(ChannelCommentsUiState(draft = "   ")))
        assertFalse(ChannelCommentsInputPolicy.canSubmitDraft(ChannelCommentsUiState(draft = "a".repeat(max + 1))))
        assertFalse(
            ChannelCommentsInputPolicy.canSubmitDraft(
                ChannelCommentsUiState(
                    draft = "ok",
                    error = ChannelPostCommentError.DiscussionGroupMemberRequired(),
                )
            )
        )
    }

    @Test
    fun `permission resolver matches author and server delete policy`() {
        val ownLegacy = ChannelPostCommentDto("c1", "me", "hi", 1L, canDelete = false)
        assertEquals(
            ChannelCommentPermissions(isOwnComment = true, canEdit = true, canDelete = true),
            resolveChannelCommentPermissions("me", ownLegacy),
        )

        val otherReadOnly = ChannelPostCommentDto("c2", "other", "hi", 1L, canDelete = false)
        assertEquals(
            ChannelCommentPermissions(isOwnComment = false, canEdit = false, canDelete = false),
            resolveChannelCommentPermissions("me", otherReadOnly),
        )

        val otherAdminDeletable = ChannelPostCommentDto("c3", "other", "hi", 1L, canDelete = true)
        assertEquals(
            ChannelCommentPermissions(isOwnComment = false, canEdit = false, canDelete = true),
            resolveChannelCommentPermissions("me", otherAdminDeletable),
        )

        val blankUser = ChannelPostCommentDto("c4", "", "hi", 1L, canDelete = false)
        assertEquals(
            ChannelCommentPermissions(isOwnComment = false, canEdit = false, canDelete = false),
            resolveChannelCommentPermissions("", blankUser),
        )
    }

    @Test
    fun `reducer enforces pagination cursor dedup and clamped totals`() {
        val c1 = ChannelPostCommentDto("c1", "u1", "Newest", 3000L)
        val c2 = ChannelPostCommentDto("c2", "u2", "Middle", 2000L)
        val c3 = ChannelPostCommentDto("c3", "u3", "Oldest", 1000L)

        val initial = ChannelCommentsReducer.onInitialLoadSuccess(
            ChannelCommentsUiState(channelId = "ch_1", isLoadingInitial = true, silentRefreshError = ChannelPostCommentError.Network()),
            ChannelPostCommentPage(comments = listOf(c1, c1, c2), hasMore = true, total = -5L),
        )
        assertEquals(listOf(c1, c2), initial.comments)
        assertEquals(0L, initial.total)
        assertFalse(initial.isLoadingInitial)
        assertNull(initial.silentRefreshError)
        assertEquals(c2, ChannelCommentsReducer.loadMoreCursor(initial))
        assertNull(ChannelCommentsReducer.loadMoreCursor(initial.copy(isLoadingInitial = true)))
        assertNull(ChannelCommentsReducer.loadMoreCursor(initial.copy(isLoadingMore = true)))
        assertNull(ChannelCommentsReducer.loadMoreCursor(initial.copy(hasMore = false)))
        assertNull(ChannelCommentsReducer.loadMoreCursor(initial.copy(comments = emptyList())))

        val afterMore = ChannelCommentsReducer.onLoadMoreSuccess(
            initial.copy(isLoadingMore = true),
            ChannelPostCommentPage(comments = listOf(c2, c3), hasMore = false, total = 3L),
        )
        assertEquals(listOf(c1, c2, c3), afterMore.comments)
        assertEquals(3L, afterMore.total)
        assertFalse(afterMore.isLoadingMore)
        assertFalse(afterMore.hasMore)
    }

    @Test
    fun `reducer silent refresh respects busy states and merges incoming items`() {
        val c1 = ChannelPostCommentDto("c1", "u1", "One", 1000L)
        val c2 = ChannelPostCommentDto("c2", "u2", "Two", 2000L)
        val idle = ChannelCommentsUiState(channelId = "ch_1", comments = listOf(c1), total = 1L)

        assertTrue(ChannelCommentsReducer.canRunSilentRefresh(idle, "ch_1", hasActiveLoad = false))
        assertFalse(ChannelCommentsReducer.canRunSilentRefresh(idle, "ch_1", hasActiveLoad = true))
        assertFalse(ChannelCommentsReducer.canRunSilentRefresh(idle, "ch_2", hasActiveLoad = false))
        assertFalse(ChannelCommentsReducer.canRunSilentRefresh(idle, " ", hasActiveLoad = false))
        assertFalse(ChannelCommentsReducer.canRunSilentRefresh(idle.copy(isLoadingInitial = true), "ch_1", false))
        assertFalse(ChannelCommentsReducer.canRunSilentRefresh(idle.copy(isLoadingMore = true), "ch_1", false))
        assertFalse(ChannelCommentsReducer.canRunSilentRefresh(idle.copy(isSubmitting = true), "ch_1", false))
        assertFalse(ChannelCommentsReducer.canRunSilentRefresh(idle.copy(editingCommentId = "c1"), "ch_1", false))
        assertFalse(ChannelCommentsReducer.canRunSilentRefresh(idle.copy(deletingCommentId = "c1"), "ch_1", false))

        val busy = idle.copy(editingCommentId = "c1")
        assertEquals(
            busy,
            ChannelCommentsReducer.onSilentRefreshSuccess(
                busy,
                ChannelPostCommentPage(comments = listOf(c2), hasMore = false, total = 9L),
            ),
        )
        assertEquals(
            busy,
            ChannelCommentsReducer.onSilentRefreshFailure(busy, ChannelPostCommentError.Network()),
        )

        val refreshed = ChannelCommentsReducer.onSilentRefreshSuccess(
            idle,
            ChannelPostCommentPage(comments = listOf(c2, c2), hasMore = true, total = 7L),
        )
        assertEquals(listOf(c2, c1), refreshed.comments)
        assertEquals(7L, refreshed.total)
        assertTrue(refreshed.hasMore)
    }

    @Test
    fun `reducer create edit delete and dispose preserve invariants`() {
        val c1 = ChannelPostCommentDto("c1", "me", "First", 1000L)
        val c2 = ChannelPostCommentDto("c2", "other", "Second", 2000L)
        val base = ChannelCommentsUiState(channelId = "ch_1", comments = listOf(c2, c1), total = 2L)

        val afterCreate = ChannelCommentsReducer.onCreateSuccess(
            base.copy(draft = "New", isSubmitting = true),
            authorId = "me",
            text = "New",
            created = CreatedChannelPostComment("c3", 3000L),
        )
        assertEquals(listOf("c3", "c2", "c1"), afterCreate.comments.map { it.id })
        assertEquals(3L, afterCreate.total)
        assertEquals("", afterCreate.draft)

        val afterDuplicateCreate = ChannelCommentsReducer.onCreateSuccess(
            afterCreate,
            authorId = "me",
            text = "New dup",
            created = CreatedChannelPostComment("c3", 3000L),
        )
        assertEquals(3, afterDuplicateCreate.comments.size)
        assertEquals(3L, afterDuplicateCreate.total)
        assertEquals("New dup", afterDuplicateCreate.comments.first().text)

        val afterEditFallback = ChannelCommentsReducer.onEditSuccess(
            afterDuplicateCreate.copy(editingCommentId = "c1", draft = "Edited", isSubmitting = true),
            targetId = "c1",
            text = "Edited",
            updated = UpdatedChannelPostComment(commentId = "", updatedAt = 0L),
            fallbackNowMs = 9000L,
        )
        assertEquals(9000L, afterEditFallback.comments.last().editedAt)
        assertEquals(1000L, afterEditFallback.comments.last().createdAt)
        assertEquals("Edited", afterEditFallback.comments.last().text)
        assertNull(afterEditFallback.editingCommentId)

        val editingOther = afterEditFallback.copy(editingCommentId = "c2", draft = "keep draft", inputError = ChannelCommentInputError.EMPTY)
        val afterDeleteNonEdited = ChannelCommentsReducer.onDeleteSuccess(editingOther, "c1")
        assertEquals(2L, afterDeleteNonEdited.total)
        assertEquals("c2", afterDeleteNonEdited.editingCommentId)
        assertEquals("keep draft", afterDeleteNonEdited.draft)
        assertEquals(ChannelCommentInputError.EMPTY, afterDeleteNonEdited.inputError)

        val afterDeleteMissing = ChannelCommentsReducer.onDeleteSuccess(afterDeleteNonEdited, "missing")
        assertEquals(2L, afterDeleteMissing.total)

        val afterDeleteEdited = ChannelCommentsReducer.onDeleteSuccess(afterDeleteMissing, "c2")
        assertEquals(1L, afterDeleteEdited.total)
        assertNull(afterDeleteEdited.editingCommentId)
        assertEquals("", afterDeleteEdited.draft)
        assertNull(afterDeleteEdited.inputError)

        val disposed = ChannelCommentsReducer.onDispose(
            afterDeleteEdited.copy(
                isLoadingInitial = true,
                isLoadingMore = true,
                isSubmitting = true,
                deletingCommentId = "c3",
            )
        )
        assertFalse(disposed.isLoadingInitial)
        assertFalse(disposed.isLoadingMore)
        assertFalse(disposed.isSubmitting)
        assertNull(disposed.deletingCommentId)
        assertEquals(listOf("c3"), disposed.comments.map { it.id })
    }
}
