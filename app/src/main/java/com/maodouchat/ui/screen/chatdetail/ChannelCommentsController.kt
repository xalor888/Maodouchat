package com.maodouchat.ui.screen.chatdetail

import android.util.Log
import com.maodouchat.network.api.ChannelPostCommentApi
import com.maodouchat.network.api.ChannelPostCommentApiClient
import com.maodouchat.network.api.ChannelPostCommentDto
import com.maodouchat.network.api.ChannelPostCommentError
import com.maodouchat.network.api.ChannelPostCommentOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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

/**
 * Pure coroutine state holder for channel post comments.
 *
 * Post-submit update strategy:
 * On HTTP 201, prepend the server-confirmed comment (`commentId`, `createdAt`) directly into
 * the local `created_at DESC` list (deduplicated by `id`) instead of issuing a redundant full
 * reload. This keeps feedback immediate and preserves loaded pagination pages.
 *
 * Post-edit / post-delete update strategy:
 * Edit replaces the matching comment's `text` and `editedAt` in place (preserving order and
 * `createdAt`; falling back to local current time if the PUT response omits `updatedAt`).
 * Delete removes the item in place.
 *
 * Total count strategy:
 * `total` comes directly from the server's latest list response (both `loadInitial` and
 * `loadMore` overwrite it with `page.total` rather than counting loaded rows). Post-submit
 * increments it by 1 in place (unless the returned `commentId` is already present), and
 * post-delete decrements it by 1 in place (floored at 0, only when the item was removed).
 */
class ChannelCommentsController(
    private val channelId: String,
    private val postId: String,
    private val currentUserId: String,
    private val api: ChannelPostCommentApi,
    private val tokenProvider: () -> String,
    private val scope: CoroutineScope,
    private val pageSize: Int = ChannelPostCommentApiClient.DEFAULT_LIMIT,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val logWarn: (String) -> Unit = { message -> runCatching { Log.w(TAG, message) } },
) {
    private val _state = MutableStateFlow(ChannelCommentsUiState(channelId = channelId))
    val state: StateFlow<ChannelCommentsUiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var submitJob: Job? = null
    private var deleteJob: Job? = null
    private var loadGeneration: Long = 0L

    fun onDraftChange(raw: String) {
        _state.update {
            it.copy(
                draft = raw,
                inputError = null,
                submitError = null,
                deleteError = null,
            )
        }
    }

    fun loadInitial() {
        cancelLoadJob()
        val generation = loadGeneration
        _state.update {
            it.copy(
                isLoadingInitial = true,
                isLoadingMore = false,
                error = null,
                loadMoreError = null,
                deleteError = null,
            )
        }
        loadJob = scope.launch {
            try {
                val outcome = api.listComments(
                    token = tokenProvider(),
                    channelId = channelId,
                    postId = postId,
                    limit = pageSize,
                    before = null,
                    beforeId = null,
                )
                if (generation != loadGeneration) return@launch
                when (outcome) {
                    is ChannelPostCommentOutcome.Success -> {
                        val page = outcome.value
                        _state.update {
                            it.copy(
                                comments = page.comments.distinctBy { item -> item.id },
                                hasMore = page.hasMore,
                                total = page.total.coerceAtLeast(0L),
                                isLoadingInitial = false,
                                error = null,
                                loadMoreError = null,
                                silentRefreshError = null,
                            )
                        }
                    }
                    is ChannelPostCommentOutcome.Failure -> {
                        _state.update {
                            it.copy(
                                isLoadingInitial = false,
                                error = outcome.error,
                            )
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            }
        }
    }

    fun loadMore() {
        val snapshot = _state.value
        if (snapshot.isLoadingInitial || snapshot.isLoadingMore || !snapshot.hasMore) return
        val cursor = snapshot.comments.lastOrNull() ?: return
        val generation = ++loadGeneration
        _state.update { it.copy(isLoadingMore = true, loadMoreError = null) }
        loadJob = scope.launch {
            try {
                val outcome = api.listComments(
                    token = tokenProvider(),
                    channelId = channelId,
                    postId = postId,
                    limit = pageSize,
                    before = cursor.createdAt,
                    beforeId = cursor.id,
                )
                if (generation != loadGeneration) return@launch
                when (outcome) {
                    is ChannelPostCommentOutcome.Success -> {
                        val page = outcome.value
                        _state.update { current ->
                            val existingIds = current.comments.mapTo(HashSet()) { it.id }
                            val appended = page.comments.filter { it.id !in existingIds }
                            current.copy(
                                comments = current.comments + appended,
                                hasMore = page.hasMore,
                                total = page.total.coerceAtLeast(0L),
                                isLoadingMore = false,
                                loadMoreError = null,
                            )
                        }
                    }
                    is ChannelPostCommentOutcome.Failure -> {
                        _state.update {
                            it.copy(
                                isLoadingMore = false,
                                loadMoreError = outcome.error,
                            )
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            }
        }
    }

    /**
     * Handles an external new-comment hint for [channelId] by silently refreshing page 1
     * when this controller matches the channel and is idle (not loading, submitting, editing,
     * or deleting). Merges results by `id` without showing full-page loading state.
     */
    fun onExternalChannelComment(channelId: String) {
        val snapshot = _state.value
        if (channelId.isBlank() || snapshot.channelId != channelId) return
        if (
            snapshot.isLoadingInitial ||
            snapshot.isLoadingMore ||
            snapshot.isSubmitting ||
            snapshot.isEditing ||
            snapshot.isDeleting ||
            loadJob?.isActive == true
        ) {
            return
        }
        val generation = ++loadGeneration
        loadJob = scope.launch {
            try {
                when (
                    val outcome = api.listComments(
                        token = tokenProvider(),
                        channelId = this@ChannelCommentsController.channelId,
                        postId = postId,
                        limit = pageSize,
                        before = null,
                        beforeId = null,
                    )
                ) {
                    is ChannelPostCommentOutcome.Success -> {
                        if (generation != loadGeneration) return@launch
                        val page = outcome.value
                        _state.update { current ->
                            if (current.isEditing || current.isDeleting || current.isSubmitting) {
                                return@update current
                            }
                            val incoming = page.comments.distinctBy { it.id }
                            val incomingIds = incoming.mapTo(HashSet()) { it.id }
                            val merged = incoming + current.comments.filterNot { it.id in incomingIds }
                            current.copy(
                                comments = merged,
                                hasMore = page.hasMore,
                                total = page.total.coerceAtLeast(0L),
                                error = null,
                                silentRefreshError = null,
                            )
                        }
                    }
                    is ChannelPostCommentOutcome.Failure -> {
                        if (generation != loadGeneration) return@launch
                        logWarn(
                            "Silent comment refresh failed for channel=$channelId post=$postId: ${outcome.error}"
                        )
                        _state.update { current ->
                            current.copy(silentRefreshError = outcome.error)
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } finally {
                if (generation == loadGeneration) {
                    loadJob = null
                }
            }
        }
    }

    fun retry() {
        val snapshot = _state.value
        if (snapshot.comments.isEmpty() || snapshot.error != null) {
            loadInitial()
        } else if (snapshot.loadMoreError != null) {
            loadMore()
        }
    }

    fun submit() {
        val snapshot = _state.value
        if (snapshot.editingCommentId != null) {
            submitEdit(snapshot.draft)
            return
        }
        if (snapshot.isSubmitting) return
        val trimmed = snapshot.draft.trim()
        if (trimmed.isEmpty()) {
            _state.update { it.copy(inputError = ChannelCommentInputError.EMPTY, submitError = null) }
            return
        }
        if (trimmed.length > ChannelPostCommentApiClient.MAX_COMMENT_LENGTH) {
            _state.update { it.copy(inputError = ChannelCommentInputError.TOO_LONG, submitError = null) }
            return
        }
        _state.update { it.copy(isSubmitting = true, inputError = null, submitError = null) }
        submitJob = scope.launch {
            try {
                when (
                    val outcome = api.postComment(
                        token = tokenProvider(),
                        channelId = channelId,
                        postId = postId,
                        text = trimmed,
                    )
                ) {
                    is ChannelPostCommentOutcome.Success -> {
                        val created = outcome.value
                        val newItem = ChannelPostCommentDto(
                            id = created.commentId,
                            authorId = currentUserId,
                            text = trimmed,
                            createdAt = created.createdAt,
                        )
                        _state.update { current ->
                            val existed = current.comments.any { it.id == newItem.id }
                            val merged = (listOf(newItem) + current.comments.filterNot { it.id == newItem.id })
                            current.copy(
                                comments = merged,
                                total = if (existed) current.total else current.total + 1L,
                                draft = "",
                                isSubmitting = false,
                                submitError = null,
                                inputError = null,
                                error = null,
                            )
                        }
                    }
                    is ChannelPostCommentOutcome.Failure -> {
                        _state.update { current ->
                            current.copy(
                                isSubmitting = false,
                                submitError = outcome.error,
                            )
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } finally {
                submitJob = null
            }
        }
    }

    fun startEdit(commentId: String, currentText: String) {
        val snapshot = _state.value
        if (commentId.isBlank() || snapshot.isSubmitting || snapshot.deletingCommentId == commentId) return
        _state.update {
            it.copy(
                editingCommentId = commentId,
                draft = currentText,
                inputError = null,
                submitError = null,
                deleteError = null,
            )
        }
    }

    fun cancelEdit() {
        val snapshot = _state.value
        if (snapshot.isSubmitting && snapshot.editingCommentId != null) return
        _state.update {
            it.copy(
                editingCommentId = null,
                draft = "",
                inputError = null,
                submitError = null,
            )
        }
    }

    fun submitEdit(newText: String = _state.value.draft) {
        val snapshot = _state.value
        val targetId = snapshot.editingCommentId ?: return
        if (snapshot.isSubmitting || snapshot.deletingCommentId == targetId) return
        val trimmed = newText.trim()
        if (trimmed.isEmpty()) {
            _state.update {
                it.copy(
                    draft = newText,
                    inputError = ChannelCommentInputError.EMPTY,
                    submitError = null,
                )
            }
            return
        }
        if (trimmed.length > ChannelPostCommentApiClient.MAX_COMMENT_LENGTH) {
            _state.update {
                it.copy(
                    draft = newText,
                    inputError = ChannelCommentInputError.TOO_LONG,
                    submitError = null,
                )
            }
            return
        }
        _state.update {
            it.copy(
                draft = newText,
                isSubmitting = true,
                inputError = null,
                submitError = null,
                deleteError = null,
            )
        }
        submitJob = scope.launch {
            try {
                when (
                    val outcome = api.updateComment(
                        token = tokenProvider(),
                        channelId = channelId,
                        postId = postId,
                        commentId = targetId,
                        text = trimmed,
                    )
                ) {
                    is ChannelPostCommentOutcome.Success -> {
                        val updatedId = outcome.value.commentId.ifBlank { targetId }
                        val editedAt = outcome.value.updatedAt?.takeIf { it > 0L } ?: nowMs()
                        _state.update { current ->
                            current.copy(
                                comments = current.comments.map { item ->
                                    if (item.id == updatedId || item.id == targetId) {
                                        item.copy(text = trimmed, editedAt = editedAt)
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
                    }
                    is ChannelPostCommentOutcome.Failure -> {
                        _state.update { current ->
                            current.copy(
                                isSubmitting = false,
                                submitError = outcome.error,
                            )
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } finally {
                submitJob = null
            }
        }
    }

    fun deleteComment(commentId: String) {
        val snapshot = _state.value
        if (commentId.isBlank() || snapshot.deletingCommentId != null) return
        _state.update { it.copy(deletingCommentId = commentId, deleteError = null) }
        deleteJob = scope.launch {
            try {
                when (
                    val outcome = api.deleteComment(
                        token = tokenProvider(),
                        channelId = channelId,
                        postId = postId,
                        commentId = commentId,
                    )
                ) {
                    is ChannelPostCommentOutcome.Success -> {
                        _state.update { current ->
                            val clearingEdit = current.editingCommentId == commentId
                            val removed = current.comments.any { it.id == commentId }
                            current.copy(
                                comments = current.comments.filterNot { it.id == commentId },
                                total = if (removed) (current.total - 1L).coerceAtLeast(0L) else current.total,
                                deletingCommentId = null,
                                deleteError = null,
                                editingCommentId = if (clearingEdit) null else current.editingCommentId,
                                draft = if (clearingEdit) "" else current.draft,
                                inputError = if (clearingEdit) null else current.inputError,
                                submitError = if (clearingEdit) null else current.submitError,
                            )
                        }
                    }
                    is ChannelPostCommentOutcome.Failure -> {
                        _state.update { current ->
                            current.copy(
                                deletingCommentId = null,
                                deleteError = outcome.error,
                            )
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } finally {
                deleteJob = null
            }
        }
    }

    fun dispose() {
        cancelLoadJob()
        submitJob?.cancel()
        submitJob = null
        deleteJob?.cancel()
        deleteJob = null
    }

    private fun cancelLoadJob() {
        loadGeneration++
        loadJob?.cancel()
        loadJob = null
    }

    private companion object {
        const val TAG = "ChannelComments"
    }
}
