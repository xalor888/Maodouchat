package com.maodouchat.ui.screen.chatdetail

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.maodouchat.core.model.Message
import com.maodouchat.domain.conversation.ChatTopic
import com.maodouchat.domain.conversation.ChatTopicMutationResult
import com.maodouchat.domain.conversation.ChatTopicPolicy
import com.maodouchat.domain.conversation.ChatTopicStoreData
import com.maodouchat.domain.conversation.ChatTopicValidationError
import com.maodouchat.util.ChatTopicPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

internal class ChatDetailTopicState(
    private val persist: (ChatTopicStoreData) -> Unit = {},
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
) {
    var data by mutableStateOf(ChatTopicStoreData())
    var activeTopicId by mutableStateOf<String?>(null)
    var showTopicsSheet by mutableStateOf(false)
    var messageForTopicPicker by mutableStateOf<Message?>(null)
    var showEditorDialog by mutableStateOf(false)
    var editorTarget by mutableStateOf<ChatTopic?>(null)
    var pendingAssignMessageId by mutableStateOf<String?>(null)
    var editorError by mutableStateOf<ChatTopicValidationError?>(null)
    var mutationVersion by mutableIntStateOf(0)
        private set

    val activeTopic: ChatTopic?
        get() = activeTopicId?.let { id -> data.topics.firstOrNull { it.id == id } }

    fun applyLoadedData(loaded: ChatTopicStoreData, expectedVersion: Int) {
        if (mutationVersion != expectedVersion) return
        data = ChatTopicPolicy.normalizeData(loaded)
        if (activeTopicId != null && data.topics.none { it.id == activeTopicId }) {
            activeTopicId = null
        }
    }

    fun openTopicsSheet() {
        showTopicsSheet = true
    }

    fun dismissTopicsSheet() {
        showTopicsSheet = false
    }

    fun openTopic(topicId: String) {
        if (data.topics.any { it.id == topicId }) {
            showTopicsSheet = false
            activeTopicId = topicId
        }
    }

    fun closeTopicView() {
        activeTopicId = null
    }

    fun openTopicPicker(message: Message) {
        messageForTopicPicker = message
    }

    fun dismissTopicPicker() {
        messageForTopicPicker = null
    }

    fun openCreateTopic(assignMessageId: String? = null) {
        editorTarget = null
        pendingAssignMessageId = assignMessageId
        editorError = null
        showEditorDialog = true
    }

    fun openEditTopic(topic: ChatTopic) {
        editorTarget = topic
        pendingAssignMessageId = null
        editorError = null
        showEditorDialog = true
    }

    fun dismissEditor() {
        showEditorDialog = false
        editorTarget = null
        pendingAssignMessageId = null
        editorError = null
    }

    fun saveTopic(title: String, iconEmoji: String): ChatTopicMutationResult {
        val target = editorTarget
        val now = nowMs()
        val result = if (target == null) {
            ChatTopicPolicy.createTopic(
                data = data,
                title = title,
                iconEmoji = iconEmoji,
                nowMs = now,
                idGenerator = idGenerator,
            )
        } else {
            ChatTopicPolicy.updateTopic(
                data = data,
                topicId = target.id,
                title = title,
                iconEmoji = iconEmoji,
                nowMs = now,
            )
        }
        if (!result.isSuccess) {
            editorError = result.error
            return result
        }
        var nextData = result.data
        val assignId = pendingAssignMessageId
        val createdTopicId = result.topic?.id
        if (target == null && !assignId.isNullOrBlank() && !createdTopicId.isNullOrBlank()) {
            nextData = ChatTopicPolicy.assignMessage(
                data = nextData,
                messageId = assignId,
                topicId = createdTopicId,
                nowMs = now,
            )
        }
        commit(nextData)
        dismissEditor()
        return result.copy(data = nextData)
    }

    fun togglePinned(topicId: String) {
        val result = ChatTopicPolicy.togglePinned(data, topicId, nowMs())
        if (result.isSuccess) {
            commit(result.data)
        }
    }

    fun toggleClosed(topicId: String) {
        val result = ChatTopicPolicy.toggleClosed(data, topicId, nowMs())
        if (result.isSuccess) {
            commit(result.data)
        }
    }

    fun deleteTopic(topicId: String) {
        val nextData = ChatTopicPolicy.deleteTopic(data, topicId)
        if (activeTopicId == topicId) {
            activeTopicId = null
        }
        commit(nextData)
    }

    fun assignMessage(messageId: String, topicId: String?) {
        val nextData = ChatTopicPolicy.assignMessage(data, messageId, topicId, nowMs())
        commit(nextData)
        messageForTopicPicker = null
    }

    private fun commit(nextData: ChatTopicStoreData) {
        mutationVersion++
        data = nextData
        persist(nextData)
    }
}

@Composable
internal fun rememberChatDetailTopicState(
    chatId: String,
    context: Context,
): ChatDetailTopicState {
    val appContext = context.applicationContext
    val coroutineScope = rememberCoroutineScope()
    val topicState = remember(chatId) {
        ChatDetailTopicState(
            persist = { nextData ->
                if (chatId.isNotBlank()) {
                    coroutineScope.launch(Dispatchers.IO) {
                        ChatTopicPreferences.save(appContext, chatId, nextData)
                    }
                }
            },
        )
    }
    LaunchedEffect(chatId) {
        if (chatId.isBlank()) return@LaunchedEffect
        val expectedVersion = topicState.mutationVersion
        val loaded = withContext(Dispatchers.IO) {
            ChatTopicPreferences.load(appContext, chatId)
        }
        topicState.applyLoadedData(loaded, expectedVersion)
    }
    return topicState
}
