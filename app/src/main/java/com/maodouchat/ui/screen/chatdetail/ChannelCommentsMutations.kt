package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.network.api.ChannelPostCommentApi
import com.maodouchat.network.api.ChannelPostCommentOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

internal class ChannelCommentsMutations(
    private val channelId: String,
    private val postId: String,
    private val currentUserId: String,
    private val api: ChannelPostCommentApi,
    private val tokenProvider: () -> String,
    private val scope: CoroutineScope,
    private val nowMs: () -> Long,
    private val state: MutableStateFlow<ChannelCommentsUiState>,
    private val mutationEpoch: AtomicLong,
    private val onMutationStarting: () -> Unit,
) {
    private var submitJob: Job? = null
    private var submitGeneration: Long = 0L
    private var deleteJob: Job? = null
    private var deleteGeneration: Long = 0L

    fun submit() {
        val snapshot = state.value
        if (snapshot.editingCommentId != null) {
            submitEdit(snapshot.draft)
            return
        }
        if (snapshot.isSubmitting) return
        val trimmed = when (val validation = ChannelCommentsInputPolicy.validate(snapshot.draft)) {
            is ChannelCommentInputValidation.Invalid -> {
                state.update { ChannelCommentsReducer.onInputRejected(it, validation.error) }
                return
            }
            is ChannelCommentInputValidation.Valid -> validation.trimmedText
        }
        onMutationStarting()
        state.update(ChannelCommentsReducer::onStartCreateSubmit)
        launchSubmit(
            request = {
                api.postComment(
                    token = tokenProvider(),
                    channelId = channelId,
                    postId = postId,
                    text = trimmed,
                )
            },
            onSuccess = { created ->
                mutationEpoch.incrementAndGet()
                state.update { current ->
                    ChannelCommentsReducer.onCreateSuccess(
                        state = current,
                        authorId = currentUserId,
                        text = trimmed,
                        created = created,
                    )
                }
            },
        )
    }

    fun startEdit(commentId: String, currentText: String) {
        val snapshot = state.value
        if (commentId.isBlank() || snapshot.isSubmitting || snapshot.deletingCommentId == commentId) return
        onMutationStarting()
        state.update { ChannelCommentsReducer.onStartEdit(it, commentId, currentText) }
    }

    fun cancelEdit() {
        val snapshot = state.value
        if (snapshot.isSubmitting && snapshot.editingCommentId != null) return
        state.update(ChannelCommentsReducer::onCancelEdit)
    }

    fun submitEdit(newText: String = state.value.draft) {
        val snapshot = state.value
        val targetId = snapshot.editingCommentId ?: return
        if (snapshot.isSubmitting || snapshot.deletingCommentId == targetId) return
        val trimmed = when (val validation = ChannelCommentsInputPolicy.validate(newText)) {
            is ChannelCommentInputValidation.Invalid -> {
                state.update {
                    ChannelCommentsReducer.onInputRejected(
                        state = it,
                        error = validation.error,
                        draftOverride = newText,
                    )
                }
                return
            }
            is ChannelCommentInputValidation.Valid -> validation.trimmedText
        }
        onMutationStarting()
        state.update { ChannelCommentsReducer.onStartEditSubmit(it, newText) }
        launchSubmit(
            request = {
                api.updateComment(
                    token = tokenProvider(),
                    channelId = channelId,
                    postId = postId,
                    commentId = targetId,
                    text = trimmed,
                )
            },
            onSuccess = { updated ->
                mutationEpoch.incrementAndGet()
                state.update { current ->
                    ChannelCommentsReducer.onEditSuccess(
                        state = current,
                        targetId = targetId,
                        text = trimmed,
                        updated = updated,
                        fallbackNowMs = nowMs(),
                    )
                }
            },
        )
    }

    fun deleteComment(commentId: String) {
        val snapshot = state.value
        if (
            commentId.isBlank() ||
            snapshot.deletingCommentId != null ||
            (snapshot.isSubmitting && snapshot.editingCommentId == commentId)
        ) {
            return
        }
        onMutationStarting()
        state.update { ChannelCommentsReducer.onStartDelete(it, commentId) }
        val requestGeneration = ++deleteGeneration
        val job = scope.launch {
            try {
                val outcome = api.deleteComment(
                    token = tokenProvider(),
                    channelId = channelId,
                    postId = postId,
                    commentId = commentId,
                )
                if (requestGeneration != deleteGeneration) return@launch
                when (outcome) {
                    is ChannelPostCommentOutcome.Success -> {
                        mutationEpoch.incrementAndGet()
                        state.update { current ->
                            ChannelCommentsReducer.onDeleteSuccess(current, commentId)
                        }
                    }
                    is ChannelPostCommentOutcome.Failure -> {
                        state.update { current ->
                            ChannelCommentsReducer.onDeleteFailure(current, outcome.error)
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } finally {
                if (requestGeneration == deleteGeneration) {
                    deleteJob = null
                }
            }
        }
        if (requestGeneration == deleteGeneration && job.isActive) {
            deleteJob = job
        }
    }

    fun cancel() {
        submitGeneration++
        submitJob?.cancel()
        submitJob = null
        deleteGeneration++
        deleteJob?.cancel()
        deleteJob = null
    }

    private fun <T> launchSubmit(
        request: suspend () -> ChannelPostCommentOutcome<T>,
        onSuccess: (T) -> Unit,
    ) {
        val requestGeneration = ++submitGeneration
        val job = scope.launch {
            try {
                val outcome = request()
                if (requestGeneration != submitGeneration) return@launch
                when (outcome) {
                    is ChannelPostCommentOutcome.Success -> onSuccess(outcome.value)
                    is ChannelPostCommentOutcome.Failure -> {
                        state.update { current ->
                            ChannelCommentsReducer.onSubmitFailure(current, outcome.error)
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } finally {
                if (requestGeneration == submitGeneration) {
                    submitJob = null
                }
            }
        }
        if (requestGeneration == submitGeneration && job.isActive) {
            submitJob = job
        }
    }
}
