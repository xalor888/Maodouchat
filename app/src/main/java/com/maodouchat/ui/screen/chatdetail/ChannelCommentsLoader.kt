package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.network.api.ChannelPostCommentApi
import com.maodouchat.network.api.ChannelPostCommentOutcome
import com.maodouchat.network.api.ChannelPostCommentPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class ChannelCommentsLoader(
    private val channelId: String,
    private val postId: String,
    private val api: ChannelPostCommentApi,
    private val tokenProvider: () -> String,
    private val scope: CoroutineScope,
    private val pageSize: Int,
    private val state: MutableStateFlow<ChannelCommentsUiState>,
    private val mutationEpoch: () -> Long,
    private val logWarn: (String) -> Unit,
) {
    private enum class LoadKind {
        INITIAL,
        LOAD_MORE,
        SILENT_REFRESH,
    }

    private var activeJob: Job? = null
    private var activeKind: LoadKind? = null
    private var generation: Long = 0L

    fun loadInitial() {
        cancelActiveLoad()
        state.update(ChannelCommentsReducer::onStartInitialLoad)
        launchLoad(
            kind = LoadKind.INITIAL,
            before = null,
            beforeId = null,
        ) { outcome ->
            when (outcome) {
                is ChannelPostCommentOutcome.Success -> {
                    state.update { current ->
                        ChannelCommentsReducer.onInitialLoadSuccess(current, outcome.value)
                    }
                }
                is ChannelPostCommentOutcome.Failure -> {
                    state.update { current ->
                        ChannelCommentsReducer.onInitialLoadFailure(current, outcome.error)
                    }
                }
            }
        }
    }

    fun loadMore() {
        if (activeJob?.isActive == true && (activeKind == LoadKind.INITIAL || activeKind == LoadKind.LOAD_MORE)) {
            return
        }
        val cursor = ChannelCommentsReducer.loadMoreCursor(state.value) ?: return
        cancelActiveLoad()
        state.update(ChannelCommentsReducer::onStartLoadMore)
        launchLoad(
            kind = LoadKind.LOAD_MORE,
            before = cursor.createdAt,
            beforeId = cursor.id,
        ) { outcome ->
            when (outcome) {
                is ChannelPostCommentOutcome.Success -> {
                    state.update { current ->
                        ChannelCommentsReducer.onLoadMoreSuccess(current, outcome.value)
                    }
                }
                is ChannelPostCommentOutcome.Failure -> {
                    state.update { current ->
                        ChannelCommentsReducer.onLoadMoreFailure(current, outcome.error)
                    }
                }
            }
        }
    }

    fun refreshSilently(eventChannelId: String) {
        val hasActiveLoad = activeJob?.isActive == true
        if (!ChannelCommentsReducer.canRunSilentRefresh(state.value, eventChannelId, hasActiveLoad)) {
            return
        }
        val startedMutationEpoch = mutationEpoch()
        generation++
        launchLoad(
            kind = LoadKind.SILENT_REFRESH,
            before = null,
            beforeId = null,
        ) { outcome ->
            if (mutationEpoch() != startedMutationEpoch) return@launchLoad
            when (outcome) {
                is ChannelPostCommentOutcome.Success -> {
                    state.update { current ->
                        ChannelCommentsReducer.onSilentRefreshSuccess(current, outcome.value)
                    }
                }
                is ChannelPostCommentOutcome.Failure -> {
                    var applied = false
                    state.update { current ->
                        if (!ChannelCommentsReducer.canApplySilentRefresh(current)) {
                            applied = false
                            current
                        } else {
                            applied = true
                            ChannelCommentsReducer.onSilentRefreshFailure(current, outcome.error)
                        }
                    }
                    if (applied) {
                        logWarn(
                            "Silent comment refresh failed for channel=$eventChannelId post=$postId: ${outcome.error}"
                        )
                    }
                }
            }
        }
    }

    fun cancelSilentRefresh() {
        if (activeKind == LoadKind.SILENT_REFRESH) {
            cancelActiveLoad()
        }
    }

    fun cancel() {
        cancelActiveLoad()
    }

    private fun cancelActiveLoad() {
        generation++
        activeJob?.cancel()
        activeJob = null
        activeKind = null
    }

    private fun launchLoad(
        kind: LoadKind,
        before: Long?,
        beforeId: String?,
        onOutcome: (ChannelPostCommentOutcome<ChannelPostCommentPage>) -> Unit,
    ) {
        val requestGeneration = generation
        val job = scope.launch {
            try {
                val outcome = api.listComments(
                    token = tokenProvider(),
                    channelId = channelId,
                    postId = postId,
                    limit = pageSize,
                    before = before,
                    beforeId = beforeId,
                )
                if (requestGeneration != generation) return@launch
                onOutcome(outcome)
            } catch (error: CancellationException) {
                throw error
            } finally {
                if (requestGeneration == generation) {
                    activeJob = null
                    activeKind = null
                }
            }
        }
        if (requestGeneration == generation && job.isActive) {
            activeJob = job
            activeKind = kind
        }
    }
}
