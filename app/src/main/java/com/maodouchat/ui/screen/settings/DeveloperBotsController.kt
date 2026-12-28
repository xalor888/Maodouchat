package com.maodouchat.ui.screen.settings

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.maodouchat.R
import com.maodouchat.data.repository.BotNetworkRepository
import com.maodouchat.domain.messaging.BotCreateInputPolicy
import com.maodouchat.domain.messaging.BotUi
import com.maodouchat.domain.messaging.SessionSnapshot
import com.maodouchat.domain.messaging.extractTokenOnce
import com.maodouchat.domain.messaging.parseBots
import com.maodouchat.security.BackgroundSessionGate
import com.maodouchat.session.CurrentSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class DeveloperBotsController(
    private val scope: CoroutineScope,
    private val repository: BotNetworkRepository = BotNetworkRepository(),
    private val sessionSnapshot: () -> SessionSnapshot = CurrentSession::snapshot,
    private val mayContinue: (expectedUserId: String, liveToken: String?, liveUserId: String?) -> Boolean =
        BackgroundSessionGate::mayContinue,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _uiState = MutableStateFlow(DeveloperBotsUiState())
    val uiState: StateFlow<DeveloperBotsUiState> = _uiState.asStateFlow()

    private val _openChatEvents = Channel<String>(Channel.BUFFERED)
    val openChatEvents: Flow<String> = _openChatEvents.receiveAsFlow()

    private var loadJob: Job? = null
    private var loadGeneration: Long = 0L
    private var stateRevision: Long = 0L
    private var loadedOwnerUserId: String? = null
    private var hasCompletedInitialLoad: Boolean = false

    fun ensureLoaded() {
        val session = currentValidSession()
        if (session == null) {
            handleMissingSessionOnLoad()
            return
        }
        val ownerUserId = session.userId.orEmpty()
        val ownerChanged = loadedOwnerUserId != null && loadedOwnerUserId != ownerUserId
        if (!ownerChanged && loadedOwnerUserId == ownerUserId && (hasCompletedInitialLoad || loadJob?.isActive == true)) {
            return
        }
        startLoad(session = session, resetForOwner = ownerChanged, forceFullLoading = false)
    }

    fun refreshBots() {
        if (_uiState.value.isBusy) return
        val session = currentValidSession()
        if (session == null) {
            handleMissingSessionOnLoad()
            return
        }
        val ownerUserId = session.userId.orEmpty()
        val ownerChanged = loadedOwnerUserId != null && loadedOwnerUserId != ownerUserId
        startLoad(session = session, resetForOwner = ownerChanged, forceFullLoading = false)
    }

    fun updateName(input: String) {
        if (_uiState.value.isCreating) return
        _uiState.update { it.copy(name = BotCreateInputPolicy.clipName(input)) }
    }

    fun updateUsername(input: String) {
        if (_uiState.value.isCreating) return
        _uiState.update { it.copy(username = BotCreateInputPolicy.sanitizeUsername(input)) }
    }

    fun updateWebhookDraft(botId: String, input: String) {
        if (_uiState.value.activeBotActionId == botId) return
        val clipped = BotCreateInputPolicy.clipWebhookUrl(input)
        _uiState.update { current ->
            val bot = current.bots.firstOrNull { it.id == botId }
            val nextDrafts = if (bot != null && clipped == bot.webhookUrl) {
                current.webhookDrafts - botId
            } else {
                current.webhookDrafts + (botId to clipped)
            }
            current.copy(webhookDrafts = nextDrafts)
        }
    }

    fun hideToken() {
        _uiState.update { it.copy(lastToken = null, lastTokenBotId = null) }
    }

    fun onTokenCopied() {
        _uiState.update {
            it.copy(
                feedback = DeveloperBotsFeedback.Message(R.string.chat_copied),
                error = null,
            )
        }
    }

    fun requestDelete(bot: BotUi) {
        if (_uiState.value.isBusy) return
        _uiState.update { it.copy(pendingDelete = bot) }
    }

    fun dismissDelete() {
        if (_uiState.value.isBusy) return
        _uiState.update { it.copy(pendingDelete = null) }
    }

    fun createBot() {
        val current = _uiState.value
        if (!current.canCreate) return
        val trimmedName = current.name.trim()
        val trimmedUsername = current.username.trim()
        runBotMutation(
            activeBotId = null,
            fallbackErrorResId = R.string.developer_bots_create_failed,
            localizeFailureCause = false,
        ) { session ->
            val result = withContext(ioDispatcher) {
                repository.createBot(
                    token = session.token,
                    name = trimmedName,
                    username = trimmedUsername,
                )
            }
            result.onSuccess { raw ->
                val ownerUserId = session.userId.orEmpty()
                if (!isSessionStillValid(ownerUserId)) return@onSuccess
                val tokenOnce = extractTokenOnce(raw)
                val created = resolveMutationBot(raw)
                invalidateInFlightLoad()
                loadedOwnerUserId = ownerUserId
                if (created != null) {
                    hasCompletedInitialLoad = true
                }
                _uiState.update { state ->
                    state.copy(
                        bots = if (created != null) upsertCreatedBot(state.bots, created) else state.bots,
                        isLoading = false,
                        name = "",
                        username = "",
                        lastToken = tokenOnce,
                        lastTokenBotId = created?.id,
                        feedback = DeveloperBotsFeedback.Message(R.string.developer_bots_created),
                    )
                }
                if (created == null) {
                    startLoad(session = session, resetForOwner = false, forceFullLoading = false)
                }
            }.onFailure {
                val ownerUserId = session.userId.orEmpty()
                if (!isSessionStillValid(ownerUserId)) return@onFailure
                _uiState.update { state ->
                    state.copy(error = DeveloperBotsError(R.string.developer_bots_create_failed))
                }
            }
        }
    }

    fun saveWebhook(botId: String) {
        val current = _uiState.value
        if (current.isBusy) return
        val bot = current.bots.firstOrNull { it.id == botId } ?: return
        val draft = current.webhookDraftFor(bot)
        val url = draft.trim()
        if (!BotCreateInputPolicy.isValidWebhookUrl(draft)) {
            _uiState.update {
                it.copy(
                    error = DeveloperBotsError(R.string.developer_bots_webhook_invalid),
                    feedback = null,
                )
            }
            return
        }
        runBotMutation(
            activeBotId = botId,
            fallbackErrorResId = R.string.developer_bots_webhook_failed,
        ) { session ->
            val result = withContext(ioDispatcher) {
                repository.setWebhook(
                    token = session.token,
                    botId = botId,
                    url = url.ifBlank { null },
                )
            }
            handleBotUpdateResult(
                session = session,
                botId = botId,
                result = result,
                fallbackErrorResId = R.string.developer_bots_webhook_failed,
                successFeedbackResId = R.string.developer_bots_webhook_updated,
                clearWebhookDraft = true,
            )
        }
    }

    fun rotateToken(botId: String) {
        val current = _uiState.value
        if (current.isBusy) return
        if (current.bots.none { it.id == botId }) return
        runBotMutation(
            activeBotId = botId,
            fallbackErrorResId = R.string.developer_bots_rotate_failed,
        ) { session ->
            val result = withContext(ioDispatcher) {
                repository.regenerateToken(token = session.token, botId = botId)
            }
            handleBotUpdateResult(
                session = session,
                botId = botId,
                result = result,
                fallbackErrorResId = R.string.developer_bots_rotate_failed,
                successFeedbackResId = R.string.developer_bots_token_rotated,
                captureTokenOnce = true,
            )
        }
    }

    fun toggleBotEnabled(botId: String) {
        val current = _uiState.value
        if (current.isBusy) return
        val bot = current.bots.firstOrNull { it.id == botId } ?: return
        val targetEnabled = !bot.enabled
        runBotMutation(
            activeBotId = botId,
            fallbackErrorResId = R.string.developer_bots_enable_failed,
        ) { session ->
            val result = withContext(ioDispatcher) {
                repository.setEnabled(
                    token = session.token,
                    botId = botId,
                    enabled = targetEnabled,
                )
            }
            handleBotUpdateResult(
                session = session,
                botId = botId,
                result = result,
                fallbackErrorResId = R.string.developer_bots_enable_failed,
                successFeedbackResId = if (targetEnabled) {
                    R.string.developer_bots_enabled_feedback
                } else {
                    R.string.developer_bots_disabled_feedback
                },
            )
        }
    }

    fun confirmDeleteBot() {
        val current = _uiState.value
        if (current.isBusy) return
        val bot = current.pendingDelete ?: return
        _uiState.update { it.copy(pendingDelete = null) }
        runBotMutation(
            activeBotId = bot.id,
            fallbackErrorResId = R.string.developer_bots_delete_failed,
        ) { session ->
            val result = withContext(ioDispatcher) {
                repository.deleteBot(token = session.token, botId = bot.id)
            }
            result.onSuccess {
                val ownerUserId = session.userId.orEmpty()
                if (!isSessionStillValid(ownerUserId)) return@onSuccess
                invalidateInFlightLoad()
                _uiState.update { state ->
                    val shouldClearToken = state.lastTokenBotId == bot.id
                    state.copy(
                        bots = state.bots.filterNot { it.id == bot.id },
                        webhookDrafts = state.webhookDrafts - bot.id,
                        lastToken = if (shouldClearToken) null else state.lastToken,
                        lastTokenBotId = if (shouldClearToken) null else state.lastTokenBotId,
                        feedback = DeveloperBotsFeedback.Message(R.string.developer_bots_deleted),
                    )
                }
            }.onFailure { failure ->
                val ownerUserId = session.userId.orEmpty()
                if (!isSessionStillValid(ownerUserId)) return@onFailure
                _uiState.update { state ->
                    state.copy(error = DeveloperBotsError(R.string.developer_bots_delete_failed, failure))
                }
            }
        }
    }

    fun openDirectChat(botId: String) {
        val current = _uiState.value
        if (current.isBusy) return
        val bot = current.bots.firstOrNull { it.id == botId } ?: return
        if (!bot.enabled) return
        runBotMutation(
            activeBotId = botId,
            fallbackErrorResId = R.string.developer_bots_open_chat_failed,
        ) { session ->
            val result = withContext(ioDispatcher) {
                repository.openDirectChat(token = session.token, botId = botId)
            }
            result.onSuccess { chat ->
                val ownerUserId = session.userId.orEmpty()
                if (!isSessionStillValid(ownerUserId)) return@onSuccess
                _openChatEvents.trySend(chat.id)
            }.onFailure { failure ->
                val ownerUserId = session.userId.orEmpty()
                if (!isSessionStillValid(ownerUserId)) return@onFailure
                _uiState.update { state ->
                    state.copy(error = DeveloperBotsError(R.string.developer_bots_open_chat_failed, failure))
                }
            }
        }
    }

    private fun handleBotUpdateResult(
        session: SessionSnapshot,
        botId: String,
        result: Result<String>,
        @StringRes fallbackErrorResId: Int,
        @StringRes successFeedbackResId: Int,
        clearWebhookDraft: Boolean = false,
        captureTokenOnce: Boolean = false,
    ) {
        val ownerUserId = session.userId.orEmpty()
        result.onSuccess { raw ->
            if (!isSessionStillValid(ownerUserId)) return@onSuccess
            val updated = resolveMutationBot(raw, expectedBotId = botId)
            val tokenOnce = if (captureTokenOnce) extractTokenOnce(raw) else null
            invalidateInFlightLoad()
            _uiState.update { state ->
                state.copy(
                    bots = if (updated != null) replaceBot(state.bots, updated) else state.bots,
                    webhookDrafts = if (clearWebhookDraft) state.webhookDrafts - botId else state.webhookDrafts,
                    lastToken = if (captureTokenOnce) tokenOnce else state.lastToken,
                    lastTokenBotId = if (captureTokenOnce) {
                        if (tokenOnce != null) botId else null
                    } else {
                        state.lastTokenBotId
                    },
                    feedback = DeveloperBotsFeedback.Message(successFeedbackResId),
                )
            }
            if (updated == null) {
                startLoad(session = session, resetForOwner = false, forceFullLoading = false)
            }
        }.onFailure { failure ->
            if (!isSessionStillValid(ownerUserId)) return@onFailure
            _uiState.update { state ->
                state.copy(error = DeveloperBotsError(fallbackErrorResId, failure))
            }
        }
    }

    private fun startLoad(
        session: SessionSnapshot,
        resetForOwner: Boolean,
        forceFullLoading: Boolean,
    ) {
        loadJob?.cancel()
        val generation = ++loadGeneration
        val revisionAtStart = stateRevision
        val ownerUserId = session.userId.orEmpty()
        loadedOwnerUserId = ownerUserId
        _uiState.update { current ->
            val base = if (resetForOwner) DeveloperBotsUiState() else current
            val showInitialLoading = forceFullLoading || resetForOwner || base.bots.isEmpty()
            base.copy(
                isLoading = showInitialLoading,
                isRefreshing = !showInitialLoading,
                error = null,
            )
        }
        loadJob = scope.launch {
            try {
                val result = withContext(ioDispatcher) {
                    repository.listBots(token = session.token)
                }
                if (!isCurrentLoad(generation, revisionAtStart, ownerUserId)) return@launch
                hasCompletedInitialLoad = true
                result.onSuccess { raw ->
                    val parsedBots = parseBots(raw)
                    _uiState.update { state ->
                        state.copy(
                            bots = parsedBots,
                            webhookDrafts = pruneWebhookDrafts(state.webhookDrafts, parsedBots),
                        )
                    }
                }.onFailure { failure ->
                    _uiState.update { state ->
                        state.copy(error = DeveloperBotsError(R.string.developer_bots_load_failed, failure))
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (!isCurrentLoad(generation, revisionAtStart, ownerUserId)) return@launch
                hasCompletedInitialLoad = true
                _uiState.update { state ->
                    state.copy(error = DeveloperBotsError(R.string.developer_bots_load_failed, failure))
                }
            } finally {
                if (loadGeneration == generation) {
                    _uiState.update { state ->
                        state.copy(isLoading = false, isRefreshing = false)
                    }
                }
            }
        }
    }

    private fun runBotMutation(
        activeBotId: String?,
        @StringRes fallbackErrorResId: Int,
        localizeFailureCause: Boolean = true,
        block: suspend (session: SessionSnapshot) -> Unit,
    ) {
        if (_uiState.value.isBusy) return
        val session = currentValidSession()
        if (session == null) {
            _uiState.update {
                it.copy(
                    error = DeveloperBotsError(fallbackErrorResId),
                    feedback = null,
                )
            }
            return
        }
        val ownerUserId = session.userId.orEmpty()
        _uiState.update {
            it.copy(
                isCreating = activeBotId == null,
                activeBotActionId = activeBotId,
                error = null,
                feedback = null,
            )
        }
        scope.launch {
            try {
                if (!isSessionStillValid(ownerUserId)) {
                    _uiState.update { state ->
                        state.copy(error = DeveloperBotsError(fallbackErrorResId))
                    }
                    return@launch
                }
                block(session)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (isSessionStillValid(ownerUserId)) {
                    val cause = if (localizeFailureCause) failure else null
                    _uiState.update { state ->
                        state.copy(error = DeveloperBotsError(fallbackErrorResId, cause))
                    }
                }
            } finally {
                _uiState.update { state ->
                    state.copy(isCreating = false, activeBotActionId = null)
                }
            }
        }
    }

    private fun invalidateInFlightLoad() {
        loadJob?.cancel()
        loadJob = null
        loadGeneration += 1
        stateRevision += 1
        _uiState.update { it.copy(isLoading = false, isRefreshing = false) }
    }

    private fun handleMissingSessionOnLoad() {
        invalidateInFlightLoad()
        loadedOwnerUserId = null
        hasCompletedInitialLoad = false
        _uiState.value = DeveloperBotsUiState(
            isLoading = false,
            error = DeveloperBotsError(R.string.developer_bots_load_failed),
        )
    }

    private fun currentValidSession(): SessionSnapshot? {
        val session = sessionSnapshot()
        val userId = session.userId.orEmpty()
        if (userId.isBlank()) return null
        return if (mayContinue(userId, session.token, session.userId)) session else null
    }

    private fun isSessionStillValid(expectedUserId: String): Boolean {
        val session = sessionSnapshot()
        return mayContinue(expectedUserId, session.token, session.userId)
    }

    private fun isCurrentLoad(generation: Long, revisionAtStart: Long, ownerUserId: String): Boolean =
        loadGeneration == generation &&
            stateRevision == revisionAtStart &&
            isSessionStillValid(ownerUserId)
}

class DeveloperBotsViewModel : ViewModel() {
    internal val controller = DeveloperBotsController(scope = viewModelScope)

    internal val uiState: StateFlow<DeveloperBotsUiState> = controller.uiState
    internal val openChatEvents: Flow<String> = controller.openChatEvents

    fun ensureLoaded() = controller.ensureLoaded()
    fun refreshBots() = controller.refreshBots()
    fun updateName(input: String) = controller.updateName(input)
    fun updateUsername(input: String) = controller.updateUsername(input)
    fun updateWebhookDraft(botId: String, input: String) = controller.updateWebhookDraft(botId, input)
    fun hideToken() = controller.hideToken()
    fun onTokenCopied() = controller.onTokenCopied()
    fun requestDelete(bot: BotUi) = controller.requestDelete(bot)
    fun dismissDelete() = controller.dismissDelete()
    fun createBot() = controller.createBot()
    fun saveWebhook(botId: String) = controller.saveWebhook(botId)
    fun rotateToken(botId: String) = controller.rotateToken(botId)
    fun toggleBotEnabled(botId: String) = controller.toggleBotEnabled(botId)
    fun confirmDeleteBot() = controller.confirmDeleteBot()
    fun openDirectChat(botId: String) = controller.openDirectChat(botId)
}
