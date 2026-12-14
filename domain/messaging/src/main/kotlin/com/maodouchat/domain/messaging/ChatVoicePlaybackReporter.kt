package com.maodouchat.domain.messaging

import com.maodouchat.core.model.ChatDetailUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// 语音"已播放"回执上报：会话隐私门禁、入队成功记账与取消传播都在这里收口。
// 播放流/回执出箱/会话门禁/Log 走端口；ViewModel 只做接线。
class ChatVoicePlaybackReporter(
    private val scope: CoroutineScope,
    private val currentUserId: () -> String,
    private val currentState: () -> ChatDetailUiState,
    private val activeChatId: () -> String,
    private val chatId: () -> String,
    private val playingMessageIds: Flow<String>,
    private val sessionMayContinue: (String) -> Boolean,
    private val privacyCapabilities: (String) -> ConversationPrivacyCapabilities?,
    private val enqueuePlayReceipt: suspend (String, String, Long?) -> Unit,
    private val logWarning: (String, Throwable?) -> Unit,
) {
    fun markVoiceMessagePlayed(messageId: String) {
        scope.launch { enqueuePlayReceiptIfAllowed(messageId) }
    }

    fun observeVoicePlayback() {
        val playedEnqueued = mutableSetOf<String>()
        playingMessageIds
            .distinctUntilChanged()
            .onEach { messageId ->
                // 同一条语音稍后再次播放也不重复上报：distinctUntilChanged 只去连续重复。
                // 只有入队成功才记账；失败/隐私跳过不写集合，下一次播放还能重试。
                if (messageId !in playedEnqueued && enqueuePlayReceiptIfAllowed(messageId)) {
                    playedEnqueued.add(messageId)
                }
            }
            .launchIn(scope)
    }

    /**
     * @return true 仅当回执真正入队成功；隐私门禁、消息缺失、非对端消息与入队失败都返回 false，
     * 由调用方决定是否允许下一次播放重试。
     */
    private suspend fun enqueuePlayReceiptIfAllowed(messageId: String): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val ownerUserId = currentUserId()
                if (
                    ownerUserId.isBlank() ||
                    ownerUserId == "me" ||
                    !sessionMayContinue(ownerUserId)
                ) {
                    return@withContext false
                }
                val state = currentState()
                val target = state.messages.firstOrNull { it.id == messageId }
                    ?: return@withContext false
                if (target.senderId == ownerUserId) return@withContext false
                val effectiveChatId = activeChatId().ifBlank { chatId() }
                // 密聊与 PIN 未解锁都不得把播放侧信道发给对端；能力缺失时 fail-closed。
                val caps = privacyCapabilities(effectiveChatId) ?: return@withContext false
                if (!ConversationPrivacyPolicy.allows(caps, PrivacyAction.PLAY_RECEIPT)) {
                    return@withContext false
                }
                val chat = state.chat
                enqueuePlayReceipt(
                    effectiveChatId,
                    messageId,
                    chat?.memberRevision.takeIf { chat?.isGroup == true },
                )
                true
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                logWarning("v2 play receipt enqueue failed: " + error.message, error)
                false
            }
        }
}
