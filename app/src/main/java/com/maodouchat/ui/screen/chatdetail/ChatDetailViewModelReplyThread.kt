package com.maodouchat.ui.screen.chatdetail

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 回复话题串：ViewModel 扩展（独立文件，避开 ChatDetailViewModel 热点行数上限）。
 * 徽章订阅整会话一次 GROUP BY 的回复数；打开串时拉取根 + 全部后代（时间升序）。
 */
internal fun ChatDetailViewModel.observeReplyCounts() {
    val cid = activeChatId.ifBlank { chatId }
    if (cid.isBlank()) return
    viewModelScope.launch {
        messageRepo.observeReplyCounts(cid).collect { counts ->
            _uiState.update { it.copy(replyCounts = counts) }
        }
    }
}

fun ChatDetailViewModel.openThread(rootId: String) {
    val cid = activeChatId.ifBlank { chatId }
    if (cid.isBlank() || rootId.isBlank()) return
    _uiState.update { it.copy(threadRootMessageId = rootId, threadMessages = emptyList()) }
    viewModelScope.launch {
        val thread = messageRepo.getThreadMessages(cid, rootId)
        _uiState.update { if (it.threadRootMessageId == rootId) it.copy(threadMessages = thread) else it }
    }
}

fun ChatDetailViewModel.closeThread() =
    _uiState.update { it.copy(threadRootMessageId = null, threadMessages = emptyList()) }
