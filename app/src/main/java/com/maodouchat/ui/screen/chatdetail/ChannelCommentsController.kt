package com.maodouchat.ui.screen.chatdetail

import android.util.Log
import com.maodouchat.network.api.ChannelPostCommentApi
import com.maodouchat.network.api.ChannelPostCommentApiClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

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

    private val mutationEpoch = AtomicLong(0L)

    private val loader = ChannelCommentsLoader(
        channelId = channelId,
        postId = postId,
        api = api,
        tokenProvider = tokenProvider,
        scope = scope,
        pageSize = pageSize,
        state = _state,
        mutationEpoch = mutationEpoch::get,
        logWarn = logWarn,
    )

    private val mutations = ChannelCommentsMutations(
        channelId = channelId,
        postId = postId,
        currentUserId = currentUserId,
        api = api,
        tokenProvider = tokenProvider,
        scope = scope,
        nowMs = nowMs,
        state = _state,
        mutationEpoch = mutationEpoch,
        onMutationStarting = loader::cancelSilentRefresh,
    )

    fun onDraftChange(raw: String) {
        _state.update { ChannelCommentsReducer.onDraftChange(it, raw) }
    }

    fun loadInitial() {
        loader.loadInitial()
    }

    fun loadMore() {
        loader.loadMore()
    }

    /**
     * Handles an external new-comment hint for [channelId] by silently refreshing page 1
     * when this controller matches the channel and is idle (not loading, submitting, editing,
     * or deleting). Merges results by `id` without showing full-page loading state.
     */
    fun onExternalChannelComment(channelId: String) {
        loader.refreshSilently(channelId)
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
        mutations.submit()
    }

    fun startEdit(commentId: String, currentText: String) {
        mutations.startEdit(commentId, currentText)
    }

    fun cancelEdit() {
        mutations.cancelEdit()
    }

    fun submitEdit(newText: String = _state.value.draft) {
        mutations.submitEdit(newText)
    }

    fun deleteComment(commentId: String) {
        mutations.deleteComment(commentId)
    }

    fun dispose() {
        loader.cancel()
        mutations.cancel()
        _state.update(ChannelCommentsReducer::onDispose)
    }

    private companion object {
        const val TAG = "ChannelComments"
    }
}
