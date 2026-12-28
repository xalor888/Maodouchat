package com.maodouchat.domain.messaging

import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import java.io.File
import java.io.Writer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// 聊天导出控制器。从 ChatDetailViewModel 抽出；导出只读本地已解密明文快照，
// 密聊一律拒绝导出（防明文泄漏），建立版本协议、流式写入与任务取消支持。
// Context/CurrentSession/BackgroundSessionGate/ChatExport/R 文案走端口，其余逻辑逐字平移。
class ChatExportController(
    private val getRecentMessages: suspend (chatId: String, limit: Int) -> List<Message>,
    private val uiState: MutableStateFlow<ChatDetailUiState>,
    private val textProvider: (ChatExportText, Array<out Any>) -> String,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val exportEnabled: () -> Boolean,
    private val currentUserId: () -> String?,
    private val sessionToken: () -> String?,
    private val sessionMayContinue: (String) -> Boolean,
    private val secretChatCapabilities: (String) -> ConversationPrivacyCapabilities?,
    private val maxMessages: Int,
    private val formatVersion: Int,
    private val writeExportFile: (
        fileName: String,
        chatName: String,
        ownerId: String,
        messages: Sequence<Message>,
        resolveSenderName: (String) -> String,
        isCancelled: () -> Boolean,
    ) -> File?,
    private val shareExportFile: (File, String) -> Boolean,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val formatExportTimestamp: (Long) -> String = { millis -> java.time.Instant.ofEpochMilli(millis).toString() },
) {
    private fun text(key: ChatExportText, vararg args: Any): String = textProvider(key, args)
    private val _exportProgress = MutableStateFlow<ChatExportProgress>(ChatExportProgress.Idle)
    val exportProgress: StateFlow<ChatExportProgress> = _exportProgress.asStateFlow()

    /**
     * 解析导出用的能力快照：取不到时按「密聊 + 锁定」处理并标记 unavailable（fail-closed），
     * 同时把会话模型/UI 上的密聊标记并进快照，避免快照与模型矛盾时放行明文。
     */
    private fun resolveExportCapabilities(
        chatId: String,
        modelSecret: Boolean,
        stateSecret: Boolean?,
    ): Pair<ConversationPrivacyCapabilities, Boolean> {
        val caps = secretChatCapabilities(chatId)
        val unavailable = caps == null
        val resolved = (caps ?: ConversationPrivacyCapabilities(isSecretChat = false, isLocked = true))
            .copy(isSecretChat = caps?.isSecretChat == true || modelSecret || stateSecret == true)
        return resolved to unavailable
    }

    private var exportJob: Job? = null

    /** 取消进行中的聊天记录导出任务。 */
    fun cancelExport(userInitiated: Boolean = false) {
        val previousJob = exportJob
        exportJob = null
        val wasRunning = previousJob?.isActive == true
        previousJob?.cancel()
        _exportProgress.value = ChatExportProgress.Idle
        if (userInitiated && wasRunning) {
            uiState.update { it.copy(exportInfoMessage = text(ChatExportText.EXPORT_CANCELLED)) }
        }
    }

    fun exportChatToSink(
        format: ChatExportFormat,
        scopeLimit: ChatExportScope,
        expectedChatId: String,
        expectedOwnerId: String,
        exportedAtMs: Long = nowMillis(),
        openWriter: () -> Writer?,
        deleteAbandonedOutput: () -> Unit = {},
    ) {
        cancelExport(userInitiated = false)
        val currentJobRef = arrayOfNulls<Job>(1)
        val launchedJob = scope.launch(start = CoroutineStart.LAZY) {
            try {
                if (!exportEnabled()) {
                    safelyDeleteAbandoned(deleteAbandonedOutput)
                    uiState.update { it.copy(exportInfoMessage = text(ChatExportText.EXPORT_DISABLED)) }
                    return@launch
                }
                val chat = uiState.value.chat
                if (chat == null || expectedChatId.isBlank() || chat.id != expectedChatId) {
                    safelyDeleteAbandoned(deleteAbandonedOutput)
                    uiState.update { it.copy(exportInfoMessage = text(ChatExportText.EXPORT_FAILED)) }
                    return@launch
                }
                val ownerId = currentUserId()?.takeIf { it.isNotBlank() && it != "me" }
                if (
                    ownerId == null ||
                    expectedOwnerId.isBlank() ||
                    ownerId != expectedOwnerId ||
                    sessionToken().isNullOrBlank() ||
                    !sessionMayContinue(ownerId)
                ) {
                    safelyDeleteAbandoned(deleteAbandonedOutput)
                    reportSessionExpired()
                    return@launch
                }
                val (initialCaps, initialCapsUnavailable) =
                    resolveExportCapabilities(chat.id, chat.isSecret, uiState.value.isSecretChat)
                if (initialCapsUnavailable || !ConversationPrivacyPolicy.allows(initialCaps, PrivacyAction.EXPORT)) {
                    safelyDeleteAbandoned(deleteAbandonedOutput)
                    uiState.update { it.copy(exportInfoMessage = text(ChatExportText.SECRET_CHAT_EXPORT_BLOCKED)) }
                    return@launch
                }
                _exportProgress.value = ChatExportProgress.Exporting(current = 0, total = 0)
                val fetched = try {
                    getRecentMessages(chat.id, scopeLimit.maxMessages + 1)
                } catch (error: CancellationException) {
                    safelyDeleteAbandoned(deleteAbandonedOutput)
                    throw error
                } catch (_: Exception) {
                    safelyDeleteAbandoned(deleteAbandonedOutput)
                    uiState.update { it.copy(exportInfoMessage = text(ChatExportText.EXPORT_FAILED)) }
                    return@launch
                }
                val liveStateAfterLoad = uiState.value
                val liveChatAfterLoad = liveStateAfterLoad.chat
                if (liveChatAfterLoad == null || liveChatAfterLoad.id != expectedChatId) {
                    safelyDeleteAbandoned(deleteAbandonedOutput)
                    uiState.update { it.copy(exportInfoMessage = text(ChatExportText.EXPORT_FAILED)) }
                    return@launch
                }
                if (!isSessionStillOwned(ownerId)) {
                    safelyDeleteAbandoned(deleteAbandonedOutput)
                    reportSessionExpired()
                    return@launch
                }
                val (capsBeforeWrite, capsUnavailableBeforeWrite) = resolveExportCapabilities(
                    chatId = liveChatAfterLoad.id,
                    modelSecret = liveChatAfterLoad.isSecret,
                    stateSecret = liveStateAfterLoad.isSecretChat,
                )
                if (
                    capsUnavailableBeforeWrite ||
                    !ConversationPrivacyPolicy.allows(capsBeforeWrite, PrivacyAction.EXPORT)
                ) {
                    safelyDeleteAbandoned(deleteAbandonedOutput)
                    uiState.update { it.copy(exportInfoMessage = text(ChatExportText.SECRET_CHAT_EXPORT_BLOCKED)) }
                    return@launch
                }
                val prepared = ChatExportSafeFormatter.prepareMessages(
                    chatId = liveChatAfterLoad.id,
                    newestFirstMessages = fetched,
                    maxMessages = scopeLimit.maxMessages,
                    nowMs = exportedAtMs,
                )
                if (prepared.messages.isEmpty()) {
                    safelyDeleteAbandoned(deleteAbandonedOutput)
                    uiState.update { it.copy(exportInfoMessage = text(ChatExportText.EXPORT_EMPTY)) }
                    return@launch
                }
                val participants = liveChatAfterLoad.participants.associateBy { it.id }
                val chatName = resolveExportChatName(liveChatAfterLoad.isGroup, liveChatAfterLoad.groupName, participants, ownerId)
                val metadata = ChatExportMetadata(
                    formatVersion = ChatExportSafeFormatter.FORMAT_VERSION,
                    chatId = liveChatAfterLoad.id,
                    chatName = chatName,
                    isGroup = liveChatAfterLoad.isGroup,
                    ownerUserId = ownerId,
                    scope = scopeLimit,
                    exportedAtMs = exportedAtMs,
                    exportedAtText = formatExportTimestamp(exportedAtMs),
                    skippedCount = prepared.skippedCount,
                    partial = prepared.partial,
                )
                val total = prepared.messages.size
                _exportProgress.value = ChatExportProgress.Exporting(current = 0, total = total)
                val writeResult = withContext(ioDispatcher) {
                    val writer = try {
                        openWriter()
                    } catch (_: Exception) {
                        null
                    } ?: return@withContext ChatExportWriteResult.Failed
                    writer.use { activeWriter ->
                        ChatExportSafeFormatter.writeStream(
                            writer = activeWriter,
                            format = format,
                            metadata = metadata,
                            messages = prepared.messages,
                            ownerId = ownerId,
                            resolveSenderName = { senderId ->
                                participants[senderId]?.name?.takeIf { it.isNotBlank() } ?: senderId
                            },
                            isCancelled = { !isActive },
                            isSessionValid = { isSessionStillOwned(ownerId) },
                            onProgress = { current, expectedTotal ->
                                if (exportJob === currentJobRef[0]) {
                                    _exportProgress.value = ChatExportProgress.Exporting(current, expectedTotal)
                                }
                            },
                        )
                    }
                }
                when (writeResult) {
                    is ChatExportWriteResult.Success -> {
                        if (!isActive) {
                            safelyDeleteAbandoned(deleteAbandonedOutput)
                        } else if (!isSessionStillOwned(ownerId)) {
                            safelyDeleteAbandoned(deleteAbandonedOutput)
                            reportSessionExpired()
                        } else {
                            uiState.update {
                                it.copy(exportInfoMessage = text(ChatExportText.EXPORT_DONE_COUNT, writeResult.exportedCount))
                            }
                        }
                    }
                    ChatExportWriteResult.Empty -> {
                        safelyDeleteAbandoned(deleteAbandonedOutput)
                        uiState.update { it.copy(exportInfoMessage = text(ChatExportText.EXPORT_EMPTY)) }
                    }
                    ChatExportWriteResult.Cancelled -> {
                        safelyDeleteAbandoned(deleteAbandonedOutput)
                    }
                    ChatExportWriteResult.SessionInvalid -> {
                        safelyDeleteAbandoned(deleteAbandonedOutput)
                        reportSessionExpired()
                    }
                    ChatExportWriteResult.Failed -> {
                        safelyDeleteAbandoned(deleteAbandonedOutput)
                        uiState.update { it.copy(exportInfoMessage = text(ChatExportText.EXPORT_FAILED)) }
                    }
                }
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable) {
                    safelyDeleteAbandoned(deleteAbandonedOutput)
                }
                throw cancelled
            } finally {
                if (exportJob === currentJobRef[0]) {
                    exportJob = null
                    _exportProgress.value = ChatExportProgress.Idle
                }
            }
        }
        currentJobRef[0] = launchedJob
        exportJob = launchedJob
        launchedJob.start()
    }

    private fun isSessionStillOwned(expectedOwnerId: String): Boolean {
        val liveOwner = currentUserId()?.takeIf { it.isNotBlank() && it != "me" } ?: return false
        if (liveOwner != expectedOwnerId) return false
        if (sessionToken().isNullOrBlank()) return false
        return sessionMayContinue(expectedOwnerId)
    }

    private fun resolveExportChatName(
        isGroup: Boolean,
        groupName: String?,
        participants: Map<String, com.maodouchat.core.model.User>,
        ownerId: String,
    ): String = if (isGroup) {
        groupName?.takeIf { it.isNotBlank() } ?: text(ChatExportText.GROUP_NAME)
    } else {
        participants.values.firstOrNull { it.id != ownerId }?.name?.takeIf { it.isNotBlank() }
            ?: text(ChatExportText.GROUP_NAME)
    }

    private fun safelyDeleteAbandoned(deleteAbandonedOutput: () -> Unit) {
        try {
            deleteAbandonedOutput()
        } catch (_: Exception) {
            // Cleanup failure must not mask the original export outcome.
        }
    }

    /** 导出本会话聊天记录（本地已解密消息 → 流式文本 → 系统分享）。上限 maxMessages 条。 */
    fun exportChatHistory() {
        cancelExport()
        exportJob = scope.launch {
            if (!exportEnabled()) {
                uiState.update { it.copy(exportInfoMessage = text(ChatExportText.EXPORT_DISABLED)) }
                return@launch
            }
            val chat = uiState.value.chat ?: return@launch
            val ownerId = currentUserId()?.takeIf { it.isNotBlank() } ?: run {
                reportSessionExpired()
                return@launch
            }
            if (!sessionMayContinue(ownerId) || sessionToken().isNullOrBlank()) {
                reportSessionExpired()
                return@launch
            }
            val (caps, capabilitiesUnavailable) =
                resolveExportCapabilities(chat.id, chat.isSecret, uiState.value.isSecretChat)
            if (capabilitiesUnavailable || !ConversationPrivacyPolicy.allows(caps, PrivacyAction.EXPORT)) {
                uiState.update { it.copy(exportInfoMessage = text(ChatExportText.SECRET_CHAT_EXPORT_BLOCKED)) }
                return@launch
            }
            // 用带 LIMIT 的 getRecentMessages 从源头限量，避免全量加载后再 takeLast 的 OOM
            val recent = try {
                getRecentMessages(chat.id, maxMessages)
                    .asReversed()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                uiState.update { it.copy(exportInfoMessage = text(ChatExportText.EXPORT_FAILED)) }
                return@launch
            }
            if (recent.isEmpty()) {
                uiState.update { it.copy(exportInfoMessage = text(ChatExportText.EXPORT_EMPTY)) }
                return@launch
            }
            val participants = chat.participants.associateBy { it.id }
            val chatName = if (chat.isGroup) {
                chat.groupName?.takeIf { it.isNotBlank() } ?: text(ChatExportText.GROUP_NAME)
            } else {
                participants.values.firstOrNull { it.id != ownerId }?.name?.takeIf { it.isNotBlank() }
                    ?: text(ChatExportText.GROUP_NAME)
            }
            if (!sessionMayContinue(ownerId)) {
                reportSessionExpired()
                return@launch
            }
            val file = withContext(ioDispatcher) {
                writeExportFile(
                    chat.id,
                    chatName,
                    ownerId,
                    recent.asSequence(),
                    { id -> participants[id]?.name?.takeIf { it.isNotBlank() } ?: id },
                    { !isActive }
                )
            }
            if (!sessionMayContinue(ownerId)) {
                reportSessionExpired()
                return@launch
            }
            if (file != null && shareExportFile(file, text(ChatExportText.EXPORT_SHARE_TITLE))) {
                uiState.update { it.copy(exportInfoMessage = text(ChatExportText.EXPORT_DONE)) }
            } else {
                uiState.update { it.copy(exportInfoMessage = text(ChatExportText.EXPORT_FAILED)) }
            }
        }
    }

    private fun reportSessionExpired() {
        uiState.update { it.copy(exportInfoMessage = text(ChatExportText.SESSION_EXPIRED)) }
    }

    /** 导出当前聊天的全部消息为 JSON 字符串（本地可读明文 content 快照，非服务端密文）。 */
    fun exportChatAsJson(): String {
        // 会话态（是谁 / 有没有令牌）读会话层；导出本身不发请求，不需要凭据本身。
        val exportOwnerUserId = currentUserId() ?: "me"
        val token = sessionToken() ?: ""
        if (
            token.isBlank() ||
            exportOwnerUserId.isBlank() ||
            exportOwnerUserId == "me" ||
            !sessionMayContinue(exportOwnerUserId)
        ) {
            return "{}"
        }
        val state = uiState.value
        val chat = state.chat ?: return "{}"
        val (caps, capabilitiesUnavailable) =
            resolveExportCapabilities(chat.id, chat.isSecret, state.isSecretChat)
        if (capabilitiesUnavailable || !ConversationPrivacyPolicy.allows(caps, PrivacyAction.EXPORT)) {
            return "{}"
        }
        // 导出只含当前已加载的分页窗口（pageLimit=200）；显式标记 partial，避免误以为备份完整。
        val partial = state.hasMoreOlderMessages
        val data = mapOf(
            "formatVersion" to formatVersion,
            "chatId" to chat.id,
            "isGroup" to chat.isGroup,
            "groupName" to chat.groupName,
            "exportedAt" to System.currentTimeMillis(),
            "messageCount" to state.messages.size,
            "partial" to partial,
            "messages" to state.messages.map {
                mapOf(
                    "id" to it.id,
                    "sender" to it.senderId,
                    "type" to it.type.name,
                    "timestamp" to it.timestamp,
                    "status" to it.status.name,
                    "content" to it.content
                )
            }
        )
        return MessageJsonPolicy.encode(data)
    }

    fun clearExportInfo() {
        uiState.update { it.copy(exportInfoMessage = null) }
    }
}
