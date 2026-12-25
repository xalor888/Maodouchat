package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.core.model.BotCommandItem
import com.maodouchat.network.api.InlineQueryApi
import com.maodouchat.network.api.InlineQueryApiClient
import com.maodouchat.network.api.InlineQueryError
import com.maodouchat.network.api.InlineQueryOutcome
import com.maodouchat.network.api.InlineQueryPollOutcome
import com.maodouchat.network.api.InlineQueryResultItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class InlineBotOption(
    val botId: String,
    val username: String,
    val name: String,
)

sealed class InlineQueryPhase {
    data object Idle : InlineQueryPhase()
    data object Loading : InlineQueryPhase()
    data class Ready(val results: List<InlineQueryResultItem>) : InlineQueryPhase()
    data object Empty : InlineQueryPhase()
    data object Timeout : InlineQueryPhase()
    data class Error(val error: InlineQueryError) : InlineQueryPhase()
}

data class InlineQueryUiState(
    val botInput: String = "",
    val query: String = "",
    val phase: InlineQueryPhase = InlineQueryPhase.Idle,
    /** 上一页 bot 给的 `nextOffset`；null = 没有下一页（不显示「加载更多」）。 */
    val nextOffset: String? = null,
    /** 正在加载下一页（按钮置灰，防连点）。 */
    val loadingMore: Boolean = false,
) {
    val results: List<InlineQueryResultItem>
        get() = (phase as? InlineQueryPhase.Ready)?.results ?: emptyList()
}

/**
 * State holder for the Bot Inline Query dialog.
 * - Debounces input changes (~300ms).
 * - Polls PENDING results up to [maxPollAttempts] times with [pollIntervalMs] spacing (default 10 × 300ms).
 * - Cancels previous requests and guards writes with a monotonic generation counter.
 * - Exposes immutable result list snapshots inside [InlineQueryPhase.Ready].
 */
class InlineQueryController(
    private val chatId: String,
    private val api: InlineQueryApi,
    private val tokenProvider: () -> String,
    private val scope: CoroutineScope,
    val knownBots: List<InlineBotOption> = emptyList(),
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    private val pollIntervalMs: Long = DEFAULT_POLL_INTERVAL_MS,
    private val maxPollAttempts: Int = DEFAULT_MAX_POLL_ATTEMPTS,
) {
    private val _state = MutableStateFlow(InlineQueryUiState())
    val state: StateFlow<InlineQueryUiState> = _state.asStateFlow()

    private var activeJob: Job? = null
    private var requestGeneration: Long = 0L

    fun onBotInputChange(raw: String) {
        _state.update { it.copy(botInput = raw) }
        scheduleDebouncedQuery()
    }

    fun selectBot(bot: InlineBotOption) {
        val display = if (bot.username.isNotBlank()) "@${bot.username}" else bot.botId
        _state.update { it.copy(botInput = display) }
        scheduleDebouncedQuery()
    }

    fun onQueryChange(raw: String) {
        val clipped = raw.take(InlineQueryApiClient.MAX_QUERY_CHARS)
        _state.update { it.copy(query = clipped) }
        scheduleDebouncedQuery()
    }

    fun clearQuery() {
        onQueryChange("")
    }

    fun retry() {
        val snapshot = _state.value
        val botId = resolveBotId(snapshot.botInput, knownBots) ?: run {
            cancelActiveJob()
            _state.update { it.copy(phase = InlineQueryPhase.Idle) }
            return
        }
        launchQuery(botId = botId, query = snapshot.query, debounce = false)
    }

    /**
     * 「加载更多」：用上一页 bot 给的 `nextOffset` 再发一次查询，结果**追加**到当前列表
     * （按 id 去重——bot 可能把上一页尾部也带回来）。没有 `nextOffset` 或正在加载时是空操作。
     */
    fun loadMore() {
        val snapshot = _state.value
        val next = snapshot.nextOffset?.takeIf { it.isNotBlank() } ?: return
        if (snapshot.loadingMore) return
        if (snapshot.phase !is InlineQueryPhase.Ready) return
        val botId = resolveBotId(snapshot.botInput, knownBots) ?: return
        launchQuery(botId = botId, query = snapshot.query, debounce = false, offset = next, append = true)
    }

    fun selectResult(item: InlineQueryResultItem, onSendText: (String) -> Unit) {
        val text = item.inputMessageText
        if (text.isBlank()) return
        cancelActiveJob()
        onSendText(text)
    }

    fun cancel() {
        cancelActiveJob()
    }

    fun dispose() {
        cancelActiveJob()
    }

    private fun scheduleDebouncedQuery() {
        val snapshot = _state.value
        val botId = resolveBotId(snapshot.botInput, knownBots)
        if (botId == null) {
            cancelActiveJob()
            _state.update { it.copy(phase = InlineQueryPhase.Idle) }
            return
        }
        launchQuery(botId = botId, query = snapshot.query, debounce = true)
    }

    private fun launchQuery(
        botId: String,
        query: String,
        debounce: Boolean,
        offset: String = "",
        append: Boolean = false,
    ) {
        cancelActiveJob()
        val generation = ++requestGeneration
        if (append) {
            // 追加模式：保留当前列表，只把 loadingMore 置位（不切 Loading，否则列表会被清掉）
            _state.update { it.copy(loadingMore = true) }
        } else if (debounce) {
            _state.update { it.copy(phase = InlineQueryPhase.Loading, nextOffset = null) }
        }
        activeJob = scope.launch {
            try {
                if (debounce && debounceMs > 0L) {
                    delay(debounceMs)
                }
                if (generation != requestGeneration) return@launch
                if (!append) {
                    _state.update { it.copy(phase = InlineQueryPhase.Loading, nextOffset = null) }
                }

                val token = tokenProvider()
                when (val start = api.startInlineQuery(token = token, chatId = chatId, botId = botId, query = query, offset = offset)) {
                    is InlineQueryOutcome.Failure -> {
                        if (generation != requestGeneration) return@launch
                        if (append) {
                            // 追加失败：保留已有列表，只把 loadingMore 复位（不清空用户已经看到的结果）
                            _state.update { it.copy(loadingMore = false) }
                        } else {
                            _state.update { it.copy(phase = InlineQueryPhase.Error(start.error), loadingMore = false) }
                        }
                        return@launch
                    }
                    is InlineQueryOutcome.Success -> {
                        val inlineQueryId = start.value
                        for (attempt in 1..maxPollAttempts) {
                            if (generation != requestGeneration) return@launch
                            when (val poll = api.pollInlineQuery(
                                token = tokenProvider(),
                                chatId = chatId,
                                inlineQueryId = inlineQueryId,
                            )) {
                                is InlineQueryOutcome.Failure -> {
                                    if (generation != requestGeneration) return@launch
                                    if (append) {
                                        _state.update { it.copy(loadingMore = false) }
                                    } else {
                                        _state.update { it.copy(phase = InlineQueryPhase.Error(poll.error), loadingMore = false) }
                                    }
                                    return@launch
                                }
                                is InlineQueryOutcome.Success -> when (val outcome = poll.value) {
                                    is InlineQueryPollOutcome.Ready -> {
                                        if (generation != requestGeneration) return@launch
                                        val immutableSnapshot = outcome.results.toList()
                                        _state.update { current ->
                                            val merged = if (append) {
                                                (current.results + immutableSnapshot).distinctBy { it.id }
                                            } else {
                                                immutableSnapshot
                                            }
                                            current.copy(
                                                phase = if (merged.isEmpty()) {
                                                    InlineQueryPhase.Empty
                                                } else {
                                                    InlineQueryPhase.Ready(merged)
                                                },
                                                nextOffset = outcome.nextOffset,
                                                loadingMore = false,
                                            )
                                        }
                                        return@launch
                                    }
                                    InlineQueryPollOutcome.Pending -> {
                                        if (attempt < maxPollAttempts && pollIntervalMs > 0L) {
                                            delay(pollIntervalMs)
                                        }
                                    }
                                }
                            }
                        }
                        if (generation != requestGeneration) return@launch
                        if (append) {
                            _state.update { it.copy(loadingMore = false) }
                        } else {
                            _state.update { it.copy(phase = InlineQueryPhase.Timeout, loadingMore = false) }
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            }
        }
    }

    private fun cancelActiveJob() {
        requestGeneration++
        activeJob?.cancel()
        activeJob = null
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MS = 300L
        const val DEFAULT_POLL_INTERVAL_MS = 300L
        const val DEFAULT_MAX_POLL_ATTEMPTS = 10

        fun botsFromCommands(botCommands: List<BotCommandItem>): List<InlineBotOption> =
            botCommands
                .distinctBy { it.botId }
                .map { InlineBotOption(botId = it.botId, username = it.username, name = it.name) }

        fun resolveBotId(input: String, knownBots: List<InlineBotOption>): String? {
            val trimmed = input.trim()
            if (trimmed.isEmpty()) return null
            val normalized = trimmed.removePrefix("@")
            if (normalized.isEmpty()) return null
            val exactId = knownBots.firstOrNull { it.botId == trimmed }
            if (exactId != null) return exactId.botId
            val byUsername = knownBots.firstOrNull {
                it.username.isNotBlank() && it.username.equals(normalized, ignoreCase = true)
            }
            if (byUsername != null) return byUsername.botId
            return trimmed
        }
    }
}
