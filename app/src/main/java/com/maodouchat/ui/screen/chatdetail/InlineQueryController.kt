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

    private fun launchQuery(botId: String, query: String, debounce: Boolean) {
        cancelActiveJob()
        val generation = ++requestGeneration
        if (debounce) {
            _state.update { it.copy(phase = InlineQueryPhase.Loading) }
        }
        activeJob = scope.launch {
            try {
                if (debounce && debounceMs > 0L) {
                    delay(debounceMs)
                }
                if (generation != requestGeneration) return@launch
                _state.update { it.copy(phase = InlineQueryPhase.Loading) }

                val token = tokenProvider()
                when (val start = api.startInlineQuery(token = token, chatId = chatId, botId = botId, query = query)) {
                    is InlineQueryOutcome.Failure -> {
                        if (generation != requestGeneration) return@launch
                        _state.update { it.copy(phase = InlineQueryPhase.Error(start.error)) }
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
                                    _state.update { it.copy(phase = InlineQueryPhase.Error(poll.error)) }
                                    return@launch
                                }
                                is InlineQueryOutcome.Success -> when (val outcome = poll.value) {
                                    is InlineQueryPollOutcome.Ready -> {
                                        if (generation != requestGeneration) return@launch
                                        val immutableSnapshot = outcome.results.toList()
                                        _state.update {
                                            it.copy(
                                                phase = if (immutableSnapshot.isEmpty()) {
                                                    InlineQueryPhase.Empty
                                                } else {
                                                    InlineQueryPhase.Ready(immutableSnapshot)
                                                }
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
                        _state.update { it.copy(phase = InlineQueryPhase.Timeout) }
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
