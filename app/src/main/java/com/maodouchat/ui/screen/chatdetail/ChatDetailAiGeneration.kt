package com.maodouchat.ui.screen.chatdetail

import androidx.lifecycle.viewModelScope
import com.maodouchat.R
import com.maodouchat.domain.messaging.AiRequestSnapshot
import com.maodouchat.data.local.entity.AiOperationError
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.AiDraftTextPolicy
import com.maodouchat.domain.messaging.MessageLookupPolicy
import com.maodouchat.domain.messaging.TimelineMessageReplacePolicy
import com.maodouchat.util.RuntimeFlags
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal fun ChatDetailViewModel.captureAiRequestSnapshot(): AiRequestSnapshot? {
    val userId = com.maodouchat.session.CurrentSession.ownerUserId()
    val chatId = activeChatId
    val state = _uiState.value
    if (chatId.isBlank() || state.currentUserId != userId || state.chat?.id != chatId ||
        !com.maodouchat.security.BackgroundSessionGate.mayContinue(
            expectedUserId = userId,
        )
    ) {
        return null
    }
    return AiRequestSnapshot(userId = userId, chatId = chatId)
}

internal fun ChatDetailViewModel.isAiRequestCurrent(snapshot: AiRequestSnapshot): Boolean =
    activeChatId == snapshot.chatId &&
        _uiState.value.currentUserId == snapshot.userId &&
        _uiState.value.chat?.id == snapshot.chatId &&
        com.maodouchat.security.BackgroundSessionGate.mayContinue(
            expectedUserId = snapshot.userId,
        )

internal fun ChatDetailViewModel.requireAiRequestCurrent(snapshot: AiRequestSnapshot) {
    if (!isAiRequestCurrent(snapshot)) {
        throw kotlinx.coroutines.CancellationException("ai_request_context_changed")
    }
}

    internal fun ChatDetailViewModel.rewriteDraft(mode: String, targetLanguage: String?) {
        val draft = _uiState.value.inputText.trim()
        if (draft.isBlank()) return
        val request = captureAiRequestSnapshot()
        if (request == null) {
            _uiState.update { it.copy(aiDraftStreamErrorCode = AiOperationError.CONTEXT_MISSING) }
            return
        }
        aiRewriteStreamJob?.cancel()
        val generation = aiRewriteGate.next()
        lastAiRewriteMode = mode
        lastAiRewriteTargetLanguage = targetLanguage
        val buffer = StringBuilder()
        var lastUiUpdateAt = 0L
        _uiState.update {
            it.copy(
                isAiWorking = true,
                aiDraftOriginal = draft,
                aiDraftPreview = "",
                isAiDraftStreaming = true,
                aiDraftStreamErrorCode = null,
                groupEncryptionWarning = null,
                aiSuggestions = emptyList(),
                aiReplyStreamErrorCode = null
            )
        }
        aiRewriteStreamJob = viewModelScope.launch {
            try {
                requireAiRequestCurrent(request)
                com.maodouchat.ai.agent.LocalAiGateway.rewrite(
                    context = getApplication(),
                    text = draft,
                    mode = mode,
                    targetLanguage = targetLanguage
                ) { delta ->
                    if (!aiRewriteGate.isCurrent(generation)) return@rewrite
                    if (!isAiRequestCurrent(request)) {
                        throw kotlinx.coroutines.CancellationException("ai_rewrite_session_changed")
                    }
                    if (delta.isEmpty() || AiDraftTextPolicy.isFull(buffer.length)) return@rewrite
                    buffer.append(delta.take(AiDraftTextPolicy.appendBudget(buffer.length)))
                    val now = System.currentTimeMillis()
                    if (now - lastUiUpdateAt >= 32L || '\n' in delta) {
                        lastUiUpdateAt = now
                        val preview = buffer.toString()
                        _uiState.update { state ->
                            if (aiRewriteGate.isCurrent(generation)) state.copy(aiDraftPreview = preview) else state
                        }
                    }
                }.fold(
                    onSuccess = { rewritten ->
                        if (!aiRewriteGate.isCurrent(generation) || !isAiRequestCurrent(request)) return@fold
                        val preview = AiDraftTextPolicy.truncate(buffer.toString().ifBlank { rewritten }.trim())
                        _uiState.update {
                            it.copy(
                                aiDraftPreview = preview,
                                isAiDraftStreaming = false,
                                isAiWorking = false,
                                aiDraftStreamErrorCode = if (preview.isBlank()) AiOperationError.EMPTY_RESULT else null
                            )
                        }
                    },
                    onFailure = { error ->
                        if (!aiRewriteGate.isCurrent(generation) || !isAiRequestCurrent(request)) return@fold
                        _uiState.update {
                            it.copy(
                                aiDraftPreview = AiDraftTextPolicy.truncate(buffer.toString().trim()),
                                isAiDraftStreaming = false,
                                isAiWorking = false,
                                aiDraftStreamErrorCode = aiOperationErrorCode(error)
                            )
                        }
                    }
                )
            } catch (error: kotlinx.coroutines.CancellationException) {
                if (aiRewriteGate.isCurrent(generation) && isAiRequestCurrent(request)) {
                    _uiState.update {
                        it.copy(isAiDraftStreaming = false, isAiWorking = false)
                    }
                }
                throw error
            }
        }
    }

fun ChatDetailViewModel.cancelAiDraftStream() {
        aiRewriteGate.invalidate()
        aiRewriteStreamJob?.cancel()
        aiRewriteStreamJob = null
        _uiState.update { state ->
            if (state.aiDraftPreview.isBlank()) {
                state.copy(
                    aiDraftOriginal = null,
                    aiDraftPreview = "",
                    isAiDraftStreaming = false,
                    aiDraftStreamErrorCode = null,
                    isAiWorking = false
                )
            } else {
                state.copy(
                    isAiDraftStreaming = false,
                    aiDraftStreamErrorCode = "CANCELLED",
                    isAiWorking = false
                )
            }
        }
    }

    fun ChatDetailViewModel.discardAiDraftPreview() {
        val wasStreaming = _uiState.value.isAiDraftStreaming
        aiRewriteGate.invalidate()
        aiRewriteStreamJob?.cancel()
        aiRewriteStreamJob = null
        _uiState.update {
            it.copy(
                aiDraftOriginal = null,
                aiDraftPreview = "",
                isAiDraftStreaming = false,
                aiDraftStreamErrorCode = null,
                isAiWorking = if (wasStreaming) false else it.isAiWorking
            )
        }
    }

    fun ChatDetailViewModel.applyAiDraftPreview() {
        val preview = AiDraftTextPolicy.truncate(_uiState.value.aiDraftPreview.trim())
        if (preview.isBlank()) return
        if (_uiState.value.isAiReplyStreaming) cancelAiReplyStream(clearSuggestions = true)
        val wasStreaming = _uiState.value.isAiDraftStreaming
        aiRewriteGate.invalidate()
        aiRewriteStreamJob?.cancel()
        aiRewriteStreamJob = null
        hasUserEditedInput = true
        _uiState.update {
            it.copy(
                inputText = preview,
                aiDraftOriginal = null,
                aiDraftPreview = "",
                isAiDraftStreaming = false,
                aiDraftStreamErrorCode = null,
                isAiWorking = if (wasStreaming) false else it.isAiWorking,
                groupEncryptionWarning = text(R.string.chat_ai_rewrite_success)
            )
        }
        scheduleDraftPersistence(preview)
    }

    fun ChatDetailViewModel.retryAiDraftStream() {
        _uiState.value.aiDraftOriginal?.takeIf(String::isNotBlank) ?: return
        requestAiRewrite(lastAiRewriteMode, lastAiRewriteTargetLanguage)
    }

    fun ChatDetailViewModel.cancelAiReplyStream(clearSuggestions: Boolean = false) {
        val wasStreaming = _uiState.value.isAiReplyStreaming
        aiReplyGate.invalidate()
        aiReplyStreamJob?.cancel()
        aiReplyStreamJob = null
        _uiState.update {
            it.copy(
                isAiReplyStreaming = false,
                isAiWorking = if (wasStreaming) false else it.isAiWorking,
                aiSuggestions = if (clearSuggestions) emptyList() else it.aiSuggestions,
                aiReplyStreamErrorCode = null
            )
        }
    }

    fun ChatDetailViewModel.retryAiReplyStream() = requestAiSuggestions(lastAiReplyTone)



    internal fun ChatDetailViewModel.translateTextMessage(
        messageId: String,
        targetLanguage: String,
        operationId: String? = null
    ) {
        // 密聊会话禁止 AI 翻译：解密明文不得送服务端 AI
        if (_uiState.value.isSecretChat == true) {
            _uiState.update { it.copy(groupEncryptionWarning = text(R.string.secret_chat_ai_blocked)) }
            return
        }
        if (!RuntimeFlags.isEnabled(getApplication(), RuntimeFlags.AI_MASTER)) {
            _uiState.update { it.copy(errorMessage = text(R.string.chat_ai_translate_disabled)) }
            return
        }

        if (_uiState.value.translatingMessageIds.contains(messageId)) {
            launchTrackedAiOperation(operationId) {
                failAiOperation(operationId, AiOperationError.CONTEXT_MISSING)
            }
            return
        }
        val message = MessageLookupPolicy.findByIdAndType(_uiState.value.messages, messageId, MessageType.TEXT, MessageType.MARKDOWN)
        if (message == null) {
            launchTrackedAiOperation(operationId) {
                failAiOperation(operationId, AiOperationError.CONTEXT_MISSING)
            }
            return
        }
        val sourceText = message.parsedContent().trim()
        if (sourceText.isBlank()) {
            launchTrackedAiOperation(operationId) {
                failAiOperation(operationId, AiOperationError.CONTEXT_MISSING)
            }
            return
        }
        val request = captureAiRequestSnapshot()
        if (request == null) {
            launchTrackedAiOperation(operationId) { failAiOperation(operationId, AiOperationError.CONTEXT_MISSING) }
            return
        }
        launchTrackedAiOperation(operationId) {
            requireAiRequestCurrent(request)
            _uiState.update {
                it.copy(
                    translatingMessageIds = it.translatingMessageIds + messageId,
                    groupEncryptionWarning = null
                )
            }
            requireAiRequestCurrent(request)
            com.maodouchat.ai.agent.LocalAiGateway.translate(
                getApplication(),
                AiDraftTextPolicy.truncate(sourceText),
                targetLanguage
            ).fold(
                onSuccess = { translatedRaw ->
                    requireAiRequestCurrent(request)
                    val translated = AiDraftTextPolicy.truncate(translatedRaw.trim())
                    if (translated.isBlank()) {
                        failAiOperation(operationId, AiOperationError.EMPTY_RESULT)
                        _uiState.update {
                            it.copy(
                                translatingMessageIds = it.translatingMessageIds - messageId,
                                groupEncryptionWarning = text(R.string.chat_translation_empty)
                            )
                        }
                        return@fold
                    }
                    val current = MessageLookupPolicy.findById(_uiState.value.messages, messageId) ?: message
                    val currentMeta = current.parsedMeta()
                    val updatedMeta = currentMeta.copy(
                        translations = currentMeta.translations + (targetLanguage to translated),
                        preferredTranslationLanguage = targetLanguage
                    )
                    val updated = current.copy(
                        content = composeContentWithMeta(current.parsedContent(), updatedMeta),
                        meta = updatedMeta
                    )
                    if (!commitAiMessageResult(operationId, updated, request.userId, request.chatId)) return@fold
                    _uiState.update { state ->
                        state.copy(
                            messages = TimelineMessageReplacePolicy.replace(state.messages, messageId, updated),
                            translatingMessageIds = state.translatingMessageIds - messageId,
                            groupEncryptionWarning = text(R.string.chat_translated)
                        )
                    }
                },
                onFailure = { error ->
                    requireAiRequestCurrent(request)
                    failAiOperation(operationId, aiOperationErrorCode(error))
                    _uiState.update {
                        it.copy(
                            translatingMessageIds = it.translatingMessageIds - messageId,
                            groupEncryptionWarning = userFacingErrorCopy(error, text(R.string.chat_translation_failed))
                        )
                    }
                }
            )
        }
    }
