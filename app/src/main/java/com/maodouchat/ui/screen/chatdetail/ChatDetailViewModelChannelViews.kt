package com.maodouchat.ui.screen.chatdetail

import androidx.lifecycle.viewModelScope
import com.maodouchat.core.model.Message
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 频道消息阅读数上报：独立扩展文件，避免继续膨胀 ChatDetailViewModel.kt。
 * 按 `chatId:messageId` 去重，失败静默忽略，仅更新当前仍处于同一频道的 uiState。
 */
internal fun ChatDetailViewModel.recordChannelMessageView(message: Message) {
    val liveState = _uiState.value
    val chat = liveState.chat ?: return
    if (!channelViewTracker.shouldRecord(message, isChannel = chat.isChannel)) return
    val targetChatId = chat.id.ifBlank { activeChatId.ifBlank { chatId } }
    if (targetChatId.isBlank()) return
    if (channelViewTracker.hasAttempted(targetChatId, message.id)) return
    viewModelScope.launch {
        val count = channelViewTracker.recordIfNeeded(targetChatId, message.id) ?: return@launch
        _uiState.update { state ->
            when {
                state.chat?.id != targetChatId -> state
                state.channelViewCounts[message.id] == count -> state
                else -> state.copy(channelViewCounts = state.channelViewCounts + (message.id to count))
            }
        }
    }
}
