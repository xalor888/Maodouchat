package com.maodouchat.ui.screen.chatdetail

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.maodouchat.R
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.domain.conversation.ChatTopicStoreData

internal class ChatTopicSyncStatus {
    var localLoadedChatId by mutableStateOf<String?>(null)
    var completedSyncCountByChat by mutableStateOf<Map<String, Int>>(emptyMap())
    var lastSyncSucceededByChat by mutableStateOf<Map<String, Boolean>>(emptyMap())
    var requestedSyncTick by mutableIntStateOf(0)
    var syncRequestedKey by mutableStateOf<String?>(null)
    var syncBaselineCount by mutableIntStateOf(0)
    var focusMessageId by mutableStateOf<String?>(null)
    var focusTargetVersion by mutableIntStateOf(0)

    fun markLocalLoaded(chatId: String) {
        localLoadedChatId = chatId
    }

    fun markSyncCompleted(chatId: String, succeeded: Boolean) {
        val nextCount = (completedSyncCountByChat[chatId] ?: 0) + 1
        completedSyncCountByChat = completedSyncCountByChat + (chatId to nextCount)
        lastSyncSucceededByChat = lastSyncSucceededByChat + (chatId to succeeded)
    }

    fun requestSyncForTarget(targetKey: String, chatId: String) {
        syncRequestedKey = targetKey
        syncBaselineCount = completedSyncCount(chatId)
        requestedSyncTick += 1
    }

    fun resetTargetSync() {
        syncRequestedKey = null
        syncBaselineCount = 0
    }

    fun isLocalLoaded(chatId: String): Boolean = chatId.isNotBlank() && localLoadedChatId == chatId

    fun completedSyncCount(chatId: String): Int = completedSyncCountByChat[chatId] ?: 0

    fun lastSyncSucceeded(chatId: String): Boolean? = lastSyncSucceededByChat[chatId]

    fun hasSyncCompletedSinceRequest(targetKey: String, chatId: String): Boolean =
        syncRequestedKey == targetKey && completedSyncCount(chatId) > syncBaselineCount

    fun setFocus(messageId: String?) {
        focusMessageId = messageId?.trim()?.takeIf(String::isNotEmpty)
        focusTargetVersion += 1
    }

    fun clearFocusIfMatches(messageId: String) {
        if (focusMessageId == messageId) {
            focusMessageId = null
        }
    }

    fun clearFocus() {
        focusMessageId = null
    }
}

internal enum class TopicNavigationFallbackReason {
    MISSING,
    SYNC_FAILED,
}

internal sealed interface TopicNavigationDecision {
    data object None : TopicNavigationDecision
    data object Wait : TopicNavigationDecision
    data class OpenTopic(val topicId: String) : TopicNavigationDecision
    data class RequestSync(val topicId: String) : TopicNavigationDecision
    data class FallbackToChat(val reason: TopicNavigationFallbackReason) : TopicNavigationDecision
}

internal fun resolveTopicNavigationDecision(
    targetTopicId: String?,
    chatLoaded: Boolean,
    initialLoadFailed: Boolean,
    isSyncedGroup: Boolean,
    currentUserId: String,
    localLoaded: Boolean,
    topicData: ChatTopicStoreData,
    isSyncing: Boolean,
    syncRequestedForTarget: Boolean,
    syncCompletedSinceRequest: Boolean,
    lastSyncSucceeded: Boolean?,
): TopicNavigationDecision {
    val cleanTopicId = targetTopicId?.trim()?.takeIf(String::isNotEmpty)
        ?: return TopicNavigationDecision.None
    if (!chatLoaded && !initialLoadFailed) return TopicNavigationDecision.Wait
    if (!localLoaded) return TopicNavigationDecision.Wait
    if (topicData.topics.any { it.id == cleanTopicId }) {
        return TopicNavigationDecision.OpenTopic(cleanTopicId)
    }
    if (!isSyncedGroup || currentUserId.isBlank()) {
        return TopicNavigationDecision.FallbackToChat(TopicNavigationFallbackReason.MISSING)
    }
    if (isSyncing) return TopicNavigationDecision.Wait
    if (!syncRequestedForTarget) {
        return TopicNavigationDecision.RequestSync(cleanTopicId)
    }
    if (!syncCompletedSinceRequest) {
        return TopicNavigationDecision.Wait
    }
    val reason = if (lastSyncSucceeded == false) {
        TopicNavigationFallbackReason.SYNC_FAILED
    } else {
        TopicNavigationFallbackReason.MISSING
    }
    return TopicNavigationDecision.FallbackToChat(reason)
}

@Composable
internal fun ChatDetailTopicNavigationEffects(
    effectiveChatId: String,
    state: ChatDetailUiState,
    topicState: ChatDetailTopicState,
    syncStatus: ChatTopicSyncStatus,
    context: Context,
    onConsumeTopicTarget: () -> Unit,
) {
    val targetTopicId = state.navigationTargetTopicId
    val targetKey = targetTopicId?.trim()?.takeIf(String::isNotEmpty)?.let { "$effectiveChatId:$it" }
    val completedCount = syncStatus.completedSyncCount(effectiveChatId)
    LaunchedEffect(
        effectiveChatId,
        targetTopicId,
        state.chat,
        state.initialLoadError,
        state.currentUserId,
        topicState.isSyncedGroup,
        topicState.data.topics,
        topicState.isSyncing,
        syncStatus.localLoadedChatId,
        syncStatus.syncRequestedKey,
        completedCount,
    ) {
        if (targetKey == null) {
            syncStatus.resetTargetSync()
            return@LaunchedEffect
        }
        val decision = resolveTopicNavigationDecision(
            targetTopicId = targetTopicId,
            chatLoaded = state.chat != null,
            initialLoadFailed = !state.initialLoadError.isNullOrBlank(),
            isSyncedGroup = topicState.isSyncedGroup,
            currentUserId = state.currentUserId,
            localLoaded = syncStatus.isLocalLoaded(effectiveChatId),
            topicData = topicState.data,
            isSyncing = topicState.isSyncing,
            syncRequestedForTarget = syncStatus.syncRequestedKey == targetKey,
            syncCompletedSinceRequest = syncStatus.hasSyncCompletedSinceRequest(targetKey, effectiveChatId),
            lastSyncSucceeded = syncStatus.lastSyncSucceeded(effectiveChatId),
        )
        when (decision) {
            TopicNavigationDecision.None,
            TopicNavigationDecision.Wait,
            -> Unit
            is TopicNavigationDecision.RequestSync -> {
                syncStatus.requestSyncForTarget(targetKey, effectiveChatId)
            }
            is TopicNavigationDecision.OpenTopic -> {
                syncStatus.resetTargetSync()
                syncStatus.setFocus(state.navigationTargetMessageId)
                topicState.openTopic(decision.topicId, state.messages)
                onConsumeTopicTarget()
            }
            is TopicNavigationDecision.FallbackToChat -> {
                syncStatus.resetTargetSync()
                syncStatus.clearFocus()
                onConsumeTopicTarget()
                val toastResId = when (decision.reason) {
                    TopicNavigationFallbackReason.SYNC_FAILED -> R.string.chat_topic_notification_sync_failed
                    TopicNavigationFallbackReason.MISSING -> R.string.chat_topic_notification_missing
                }
                Toast.makeText(context, context.getString(toastResId), Toast.LENGTH_SHORT).show()
            }
        }
    }
    LaunchedEffect(topicState.activeTopicId) {
        if (topicState.activeTopicId == null && targetTopicId.isNullOrBlank()) {
            syncStatus.clearFocus()
        }
    }
}
