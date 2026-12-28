package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.network.api.ChannelPostCommentApiClient
import com.maodouchat.network.api.ChannelPostCommentDto
import com.maodouchat.network.api.ChannelPostCommentError
import com.maodouchat.network.api.ChannelPostCommentPage
import com.maodouchat.network.api.CreatedChannelPostComment
import com.maodouchat.network.api.UpdatedChannelPostComment

enum class ChannelCommentInputError {
    EMPTY,
    TOO_LONG,
}

data class ChannelCommentsUiState(
    val channelId: String = "",
    val comments: List<ChannelPostCommentDto> = emptyList(),
    val isLoadingInitial: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val total: Long = 0L,
    val error: ChannelPostCommentError? = null,
    val loadMoreError: ChannelPostCommentError? = null,
    val silentRefreshError: ChannelPostCommentError? = null,
    val draft: String = "",
    val isSubmitting: Boolean = false,
    val submitError: ChannelPostCommentError? = null,
    val inputError: ChannelCommentInputError? = null,
    val editingCommentId: String? = null,
    val deletingCommentId: String? = null,
    val deleteError: ChannelPostCommentError? = null,
) {
    val isEmpty: Boolean
        get() = !isLoadingInitial && error == null && comments.isEmpty()

    val isEditing: Boolean
        get() = editingCommentId != null

    val isDeleting: Boolean
        get() = deletingCommentId != null

    val isAccessBlocked: Boolean
        get() = error is ChannelPostCommentError.DiscussionGroupNotBound ||
            error is ChannelPostCommentError.DiscussionGroupMemberRequired ||
            error is ChannelPostCommentError.PostNotFound ||
            error is ChannelPostCommentError.ChannelNotFound ||
            error is ChannelPostCommentError.NotAChannel
}

internal data class ChannelCommentPermissions(
    val isOwnComment: Boolean,
    val canEdit: Boolean,
    val canDelete: Boolean,
)

internal fun resolveChannelCommentPermissions(
    currentUserId: String,
    comment: ChannelPostCommentDto,
): ChannelCommentPermissions {
    val isOwn = currentUserId.isNotBlank() && comment.authorId == currentUserId
    return ChannelCommentPermissions(
        isOwnComment = isOwn,
        canEdit = isOwn,
        canDelete = isOwn || comment.canDelete,
    )
}

internal sealed interface ChannelCommentInputValidation {
    data class Valid(val trimmedText: String) : ChannelCommentInputValidation
    data class Invalid(val error: ChannelCommentInputError) : ChannelCommentInputValidation
}

internal object ChannelCommentsInputPolicy {
    fun validate(
        raw: String,
        maxLength: Int = ChannelPostCommentApiClient.MAX_COMMENT_LENGTH,
    ): ChannelCommentInputValidation {
        val trimmed = raw.trim()
        return when {
            trimmed.isEmpty() -> ChannelCommentInputValidation.Invalid(ChannelCommentInputError.EMPTY)
            trimmed.length > maxLength -> ChannelCommentInputValidation.Invalid(ChannelCommentInputError.TOO_LONG)
            else -> ChannelCommentInputValidation.Valid(trimmed)
        }
    }

    fun isOverLimit(
        raw: String,
        maxLength: Int = ChannelPostCommentApiClient.MAX_COMMENT_LENGTH,
    ): Boolean = raw.trim().length > maxLength

    fun canSubmitDraft(
        state: ChannelCommentsUiState,
        overLimit: Boolean = isOverLimit(state.draft),
    ): Boolean = !state.isAccessBlocked && state.draft.isNotBlank() && !overLimit
}

internal object ChannelCommentsReducer {
    fun onDraftChange(state: ChannelCommentsUiState, raw: String): ChannelCommentsUiState =
        state.copy(
            draft = raw,
            inputError = null,
            submitError = null,
            deleteError = null,
        )

    fun loadMoreCursor(state: ChannelCommentsUiState): ChannelPostCommentDto? {
        if (state.isLoadingInitial || state.isLoadingMore || !state.hasMore) return null
        return state.comments.lastOrNull()
    }

    fun canRunSilentRefresh(
        state: ChannelCommentsUiState,
        eventChannelId: String,
        hasActiveLoad: Boolean,
    ): Boolean {
        if (eventChannelId.isBlank() || state.channelId != eventChannelId) return false
        if (hasActiveLoad) return false
        return canApplySilentRefresh(state)
    }

    fun canApplySilentRefresh(state: ChannelCommentsUiState): Boolean =
        !state.isLoadingInitial &&
            !state.isLoadingMore &&
            !state.isSubmitting &&
            !state.isEditing &&
            !state.isDeleting

    fun onStartInitialLoad(state: ChannelCommentsUiState): ChannelCommentsUiState =
        state.copy(
            isLoadingInitial = true,
            isLoadingMore = false,
            error = null,
            loadMoreError = null,
            deleteError = null,
        )

    fun onInitialLoadSuccess(
        state: ChannelCommentsUiState,
        page: ChannelPostCommentPage,
    ): ChannelCommentsUiState =
        state.copy(
            comments = page.comments.distinctBy { item -> item.id },
            hasMore = page.hasMore,
            total = page.total.coerceAtLeast(0L),
            isLoadingInitial = false,
            error = null,
            loadMoreError = null,
            silentRefreshError = null,
        )

    fun onInitialLoadFailure(
        state: ChannelCommentsUiState,
        error: ChannelPostCommentError,
    ): ChannelCommentsUiState =
        state.copy(
            isLoadingInitial = false,
            error = error,
        )

    fun onStartLoadMore(state: ChannelCommentsUiState): ChannelCommentsUiState =
        state.copy(
            isLoadingMore = true,
            loadMoreError = null,
        )

    fun onLoadMoreSuccess(
        state: ChannelCommentsUiState,
        page: ChannelPostCommentPage,
    ): ChannelCommentsUiState {
        val existingIds = state.comments.mapTo(HashSet()) { it.id }
        val appended = page.comments.filter { it.id !in existingIds }
        return state.copy(
            comments = state.comments + appended,
            hasMore = page.hasMore,
            total = page.total.coerceAtLeast(0L),
            isLoadingMore = false,
            loadMoreError = null,
        )
    }

    fun onLoadMoreFailure(
        state: ChannelCommentsUiState,
        error: ChannelPostCommentError,
    ): ChannelCommentsUiState =
        state.copy(
            isLoadingMore = false,
            loadMoreError = error,
        )

    fun onSilentRefreshSuccess(
        state: ChannelCommentsUiState,
        page: ChannelPostCommentPage,
    ): ChannelCommentsUiState {
        if (!canApplySilentRefresh(state)) return state
        val incoming = page.comments.distinctBy { it.id }
        val incomingIds = incoming.mapTo(HashSet()) { it.id }
        val merged = incoming + state.comments.filterNot { it.id in incomingIds }
        return state.copy(
            comments = merged,
            hasMore = page.hasMore,
            total = page.total.coerceAtLeast(0L),
            error = null,
            silentRefreshError = null,
        )
    }

    fun onSilentRefreshFailure(
        state: ChannelCommentsUiState,
        error: ChannelPostCommentError,
    ): ChannelCommentsUiState {
        if (!canApplySilentRefresh(state)) return state
        return state.copy(silentRefreshError = error)
    }

    fun onInputRejected(
        state: ChannelCommentsUiState,
        error: ChannelCommentInputError,
        draftOverride: String? = null,
    ): ChannelCommentsUiState =
        state.copy(
            draft = draftOverride ?: state.draft,
            inputError = error,
            submitError = null,
        )

    fun onStartCreateSubmit(state: ChannelCommentsUiState): ChannelCommentsUiState =
        state.copy(
            isSubmitting = true,
            inputError = null,
            submitError = null,
        )

    fun onCreateSuccess(
        state: ChannelCommentsUiState,
        authorId: String,
        text: String,
        created: CreatedChannelPostComment,
    ): ChannelCommentsUiState {
        val newItem = ChannelPostCommentDto(
            id = created.commentId,
            authorId = authorId,
            text = text,
            createdAt = created.createdAt,
        )
        val existed = state.comments.any { it.id == newItem.id }
        val merged = listOf(newItem) + state.comments.filterNot { it.id == newItem.id }
        return state.copy(
            comments = merged,
            total = if (existed) state.total else state.total + 1L,
            draft = "",
            isSubmitting = false,
            submitError = null,
            inputError = null,
            error = null,
        )
    }

    fun onStartEdit(
        state: ChannelCommentsUiState,
        commentId: String,
        currentText: String,
    ): ChannelCommentsUiState =
        state.copy(
            editingCommentId = commentId,
            draft = currentText,
            inputError = null,
            submitError = null,
            deleteError = null,
        )

    fun onCancelEdit(state: ChannelCommentsUiState): ChannelCommentsUiState =
        state.copy(
            editingCommentId = null,
            draft = "",
            inputError = null,
            submitError = null,
        )

    fun onStartEditSubmit(
        state: ChannelCommentsUiState,
        newText: String,
    ): ChannelCommentsUiState =
        state.copy(
            draft = newText,
            isSubmitting = true,
            inputError = null,
            submitError = null,
            deleteError = null,
        )

    fun onEditSuccess(
        state: ChannelCommentsUiState,
        targetId: String,
        text: String,
        updated: UpdatedChannelPostComment,
        fallbackNowMs: Long,
    ): ChannelCommentsUiState {
        val updatedId = updated.commentId.ifBlank { targetId }
        val editedAt = updated.updatedAt?.takeIf { it > 0L } ?: fallbackNowMs
        return state.copy(
            comments = state.comments.map { item ->
                if (item.id == updatedId || item.id == targetId) {
                    item.copy(text = text, editedAt = editedAt)
                } else {
                    item
                }
            },
            editingCommentId = null,
            draft = "",
            isSubmitting = false,
            submitError = null,
            inputError = null,
        )
    }

    fun onSubmitFailure(
        state: ChannelCommentsUiState,
        error: ChannelPostCommentError,
    ): ChannelCommentsUiState =
        state.copy(
            isSubmitting = false,
            submitError = error,
        )

    fun onStartDelete(
        state: ChannelCommentsUiState,
        commentId: String,
    ): ChannelCommentsUiState =
        state.copy(
            deletingCommentId = commentId,
            deleteError = null,
        )

    fun onDeleteSuccess(
        state: ChannelCommentsUiState,
        commentId: String,
    ): ChannelCommentsUiState {
        val clearingEdit = state.editingCommentId == commentId
        val removed = state.comments.any { it.id == commentId }
        return state.copy(
            comments = state.comments.filterNot { it.id == commentId },
            total = if (removed) (state.total - 1L).coerceAtLeast(0L) else state.total,
            deletingCommentId = null,
            deleteError = null,
            editingCommentId = if (clearingEdit) null else state.editingCommentId,
            draft = if (clearingEdit) "" else state.draft,
            inputError = if (clearingEdit) null else state.inputError,
            submitError = if (clearingEdit) null else state.submitError,
        )
    }

    fun onDeleteFailure(
        state: ChannelCommentsUiState,
        error: ChannelPostCommentError,
    ): ChannelCommentsUiState =
        state.copy(
            deletingCommentId = null,
            deleteError = error,
        )

    fun onDispose(state: ChannelCommentsUiState): ChannelCommentsUiState =
        state.copy(
            isLoadingInitial = false,
            isLoadingMore = false,
            isSubmitting = false,
            deletingCommentId = null,
        )
}
