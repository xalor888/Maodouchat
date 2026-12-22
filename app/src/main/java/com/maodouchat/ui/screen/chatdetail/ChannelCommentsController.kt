package com.maodouchat.ui.screen.chatdetail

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
    val comments: List<ChannelPostCommentDto> = emptyList(),
    val isLoadingInitial: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val error: ChannelPostCommentError? = null,
    val loadMoreError: ChannelPostCommentError? = null,
    val draft: String = "",
    val isSubmitting: Boolean = false,
    val submitError: ChannelPostCommentError? = null,
    val inputError: ChannelCommentInputError? = null,
) {
    val isEmpty: Boolean
        get() = !isLoadingInitial && error == null && comments.isEmpty()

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
 */
class ChannelCommentsController(
    private val channelId: String,
    private val postId: String,
    private val currentUserId: String,
    private val api: ChannelPostCommentApi,
    private val tokenProvider: () -> String,
    private val scope: CoroutineScope,
    private val pageSize: Int = ChannelPostCommentApiClient.DEFAULT_LIMIT,
) {
    private val _state = MutableStateFlow(ChannelCommentsUiState())
    val state: StateFlow<ChannelCommentsUiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var submitJob: Job? = null
    private var loadGeneration: Long = 0L

    fun onDraftChange(raw: String) {
        _state.update { it.copy(draft = raw, inputError = null, submitError = null) }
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
                                isLoadingInitial = false,
                                error = null,
                                loadMoreError = null,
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
                            val merged = (listOf(newItem) + current.comments.filterNot { it.id == newItem.id })
                            current.copy(
                                comments = merged,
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

    fun dispose() {
        cancelLoadJob()
        submitJob?.cancel()
        submitJob = null
    }

    private fun cancelLoadJob() {
        loadGeneration++
        loadJob?.cancel()
        loadJob = null
    }
}
