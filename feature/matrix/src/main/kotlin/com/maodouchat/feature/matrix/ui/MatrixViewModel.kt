package com.maodouchat.feature.matrix.ui

import android.app.Application
import android.content.ContentResolver
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.maodouchat.feature.matrix.R
import com.maodouchat.feature.matrix.data.HttpMatrixApi
import com.maodouchat.feature.matrix.data.MatrixRepository
import com.maodouchat.feature.matrix.data.MatrixSdkTimeline
import com.maodouchat.feature.matrix.data.MatrixVerificationState
import com.maodouchat.feature.matrix.domain.MatrixAiAvailability
import com.maodouchat.feature.matrix.domain.MatrixAiPolicy
import com.maodouchat.feature.matrix.domain.MatrixAiServiceHolder
import com.maodouchat.feature.matrix.domain.MatrixAttachment
import com.maodouchat.feature.matrix.domain.MatrixAttachmentPolicy
import com.maodouchat.feature.matrix.domain.MatrixAttachmentTransfer
import com.maodouchat.feature.matrix.domain.MatrixAttachmentValidation
import com.maodouchat.feature.matrix.domain.MatrixDownloadResult
import com.maodouchat.feature.matrix.domain.MatrixHistorySearchPolicy
import com.maodouchat.feature.matrix.domain.MatrixHttpHistoryPager
import com.maodouchat.feature.matrix.domain.MatrixLoginResult
import com.maodouchat.feature.matrix.domain.MatrixMessage
import com.maodouchat.feature.matrix.domain.MatrixMessageSearchHit
import com.maodouchat.feature.matrix.domain.MatrixRoomSummary
import com.maodouchat.feature.matrix.domain.MatrixRuntimeHooks
import com.maodouchat.feature.matrix.domain.MatrixRoomHistoryPager
import com.maodouchat.feature.matrix.domain.MatrixSdkResult
import com.maodouchat.feature.matrix.domain.MatrixSession
import com.maodouchat.feature.matrix.domain.MatrixSessionStore
import com.maodouchat.feature.matrix.domain.MatrixSyncBackend
import com.maodouchat.feature.matrix.domain.MatrixSyncState
import com.maodouchat.feature.matrix.domain.MatrixUploadResult
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.matrix.rustcomponents.sdk.RoomNotificationMode

data class MatrixImageViewer(
    val fileName: String,
    val bytes: ByteArray,
)

sealed interface MatrixMessageSearchState {
    data object Idle : MatrixMessageSearchState
    data class Searching(val query: String, val pagesLoaded: Int = 0) : MatrixMessageSearchState
    data class Results(
        val query: String,
        val hits: List<MatrixMessageSearchHit>,
    ) : MatrixMessageSearchState
    data class Empty(val query: String) : MatrixMessageSearchState
    data class Failed(val query: String, val message: String) : MatrixMessageSearchState
}

enum class MatrixAiKind { SUMMARY, TRANSLATE, REPLY }

sealed interface MatrixAiDialog {
    val kind: MatrixAiKind

    data class Loading(override val kind: MatrixAiKind) : MatrixAiDialog

    data class Text(
        override val kind: MatrixAiKind,
        val content: String,
        val original: String? = null,
    ) : MatrixAiDialog

    data class Suggestions(
        override val kind: MatrixAiKind,
        val items: List<String>,
    ) : MatrixAiDialog

    data class Error(
        override val kind: MatrixAiKind,
        val message: String,
    ) : MatrixAiDialog
}

data class MatrixUiState(
    val session: MatrixSession? = null,
    val rooms: List<MatrixRoomSummary> = emptyList(),
    val selectedRoom: MatrixRoomSummary? = null,
    val messages: List<MatrixMessage> = emptyList(),
    val isLoading: Boolean = false,
    val isSending: Boolean = false,
    val isUploading: Boolean = false,
    val isCreatingRoom: Boolean = false,
    val isSyncing: Boolean = false,
    val errorMessage: String? = null,
    val syncStatus: String = "",
    val backend: MatrixSyncBackend = MatrixSyncBackend.SDK,
    val roomMuted: Boolean = false,
    val verification: MatrixVerificationState = MatrixVerificationState.Idle,
    val viewer: MatrixImageViewer? = null,
    val aiAvailability: MatrixAiAvailability = MatrixAiAvailability.UNAVAILABLE,
    val aiDialog: MatrixAiDialog? = null,
    val draftInsert: String? = null,
    val messageSearch: MatrixMessageSearchState = MatrixMessageSearchState.Idle,
    val highlightedEventId: String? = null,
)

class MatrixViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application
    private val repository = MatrixRepository(
        context = application,
        api = HttpMatrixApi(),
        sessionStore = MatrixSessionStore(application),
    )
    private val _state = MutableStateFlow(
        MatrixUiState(
            syncStatus = application.getString(R.string.matrix_status_unsynced),
        ),
    )
    val state: StateFlow<MatrixUiState> = _state.asStateFlow()
    private val transfer = MatrixAttachmentTransfer(
        uploader = repository::sendAttachment,
        downloader = repository::fullMedia,
    )

    private var syncJob: Job? = null
    private var roomJob: Job? = null
    private var searchJob: Job? = null
    private var highlightJob: Job? = null
    private var pendingRoomId: String? = null
    private var sdkTimeline: MatrixSdkTimeline? = null
    private var httpPager: MatrixHttpHistoryPager? = null

    init {
        viewModelScope.launch {
            repository.verificationState().collect { verification ->
                _state.update { it.copy(verification = verification) }
            }
        }
        val saved = repository.savedSession()
        if (saved != null) {
            _state.update { it.copy(session = saved) }
            connect(saved)
        }
    }

    fun login(homeserverUrl: String, username: String, password: String) {
        if (_state.value.isLoading) return
        _state.update { it.copy(isLoading = true, errorMessage = null) }
        viewModelScope.launch {
            when (val result = repository.login(homeserverUrl, username, password)) {
                is MatrixLoginResult.Success -> {
                    _state.update {
                        it.copy(
                            session = result.session,
                            isLoading = false,
                            syncStatus = if (result.backend == "Rust SDK") "Rust SDK" else "REST",
                        )
                    }
                    MatrixRuntimeHooks.start(app)
                    connect(result.session)
                }
                is MatrixLoginResult.Failure -> {
                    _state.update {
                        it.copy(isLoading = false, errorMessage = result.reason)
                    }
                }
            }
        }
    }

    fun refresh() {
        val session = _state.value.session ?: return
        connect(session, force = true)
    }

    fun openRoomById(roomId: String?) {
        if (roomId.isNullOrBlank()) return
        val room = _state.value.rooms.firstOrNull { it.roomId == roomId }
        if (room != null) {
            openRoom(room)
        } else {
            pendingRoomId = roomId
        }
    }

    fun openRoom(room: MatrixRoomSummary) {
        roomJob?.cancel()
        searchJob?.cancel()
        highlightJob?.cancel()
        sdkTimeline?.close()
        sdkTimeline = null
        httpPager = null
        MatrixRuntimeHooks.openRoomId = room.roomId
        _state.update { current ->
            current.copy(
                selectedRoom = room,
                messages = emptyList(),
                isLoading = true,
                errorMessage = null,
                backend = current.session?.let(repository::backendFor) ?: current.backend,
                messageSearch = MatrixMessageSearchState.Idle,
                highlightedEventId = null,
                draftInsert = null,
            )
        }
        val session = _state.value.session ?: return
        roomJob = viewModelScope.launch {
            launch {
                runCatching { repository.notificationMode(room.roomId) }
                    .onSuccess { mode ->
                        _state.update { it.copy(roomMuted = mode == RoomNotificationMode.MUTE) }
                    }
            }
            if (room.isInvited) {
                when (val joined = repository.acceptInvite(room.roomId)) {
                    is MatrixSdkResult.Failure ->
                        _state.update { it.copy(errorMessage = joined.reason) }
                    is MatrixSdkResult.Success -> Unit
                }
            }
            val timeline = repository.openSdkTimeline(room.roomId)
            if (timeline is MatrixSdkResult.Success) {
                openSdkTimeline(timeline.value)
            } else {
                loadHttpMessages(session, room)
            }
        }
    }

    private suspend fun openSdkTimeline(timeline: MatrixSdkTimeline) {
        sdkTimeline = timeline
        try {
            timeline.subscribe()
            _state.update { it.copy(isLoading = false, backend = MatrixSyncBackend.SDK) }
            timeline.messages.collect { messages ->
                _state.update { it.copy(messages = messages, isLoading = false) }
            }
        } finally {
            if (sdkTimeline === timeline) sdkTimeline = null
            timeline.close()
        }
    }

    private suspend fun loadHttpMessages(session: MatrixSession, room: MatrixRoomSummary) {
        runCatching { repository.httpMessagesPage(session, room.roomId, from = null) }
            .onSuccess { page ->
                httpPager = MatrixHttpHistoryPager(
                    initialMessages = page.messages,
                    initialNextFrom = page.nextFrom,
                    loadPage = { from, limit ->
                        repository.httpMessagesPage(session, room.roomId, from, limit)
                    },
                    onMessages = { paged ->
                        if (_state.value.selectedRoom?.roomId == room.roomId) {
                            _state.update { current ->
                                current.copy(
                                    messages = (current.messages + paged)
                                        .distinctBy { it.eventId }
                                        .sortedBy { it.timestamp },
                                )
                            }
                        }
                    },
                )
                _state.update { it.copy(messages = page.messages, isLoading = false) }
            }
            .onFailure { error ->
                _state.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = error.message ?: app.getString(R.string.matrix_error_load_messages),
                    )
                }
            }
    }

    fun closeRoom() {
        roomJob?.cancel()
        searchJob?.cancel()
        highlightJob?.cancel()
        sdkTimeline?.close()
        sdkTimeline = null
        httpPager = null
        roomJob = null
        MatrixRuntimeHooks.openRoomId = null
        _state.update {
            it.copy(
                selectedRoom = null,
                messages = emptyList(),
                roomMuted = false,
                errorMessage = null,
                messageSearch = MatrixMessageSearchState.Idle,
                highlightedEventId = null,
            )
        }
    }

    fun searchMessages(query: String) {
        val trimmed = query.trim()
        searchJob?.cancel()
        if (trimmed.isEmpty()) {
            _state.update { it.copy(messageSearch = MatrixMessageSearchState.Idle) }
            return
        }
        val snapshot = _state.value.messages
        _state.update { it.copy(messageSearch = MatrixMessageSearchState.Searching(trimmed)) }
        searchJob = viewModelScope.launch {
            try {
                // 先查已加载窗口，再按页回溯 SDK 加密存储里的历史；命中的历史
                // 事件会进入同一条 live timeline，所以点击后仍能滚到原消息。
                val hits = withContext(Dispatchers.Default) {
                    MatrixHistorySearchPolicy.search(
                        pager = historyPager(),
                        loaded = snapshot,
                        query = trimmed,
                        onProgress = { pages ->
                            _state.update { current ->
                                val searching = current.messageSearch
                                if (searching is MatrixMessageSearchState.Searching &&
                                    searching.query == trimmed
                                ) {
                                    current.copy(
                                        messageSearch = MatrixMessageSearchState.Searching(trimmed, pages),
                                    )
                                } else {
                                    current
                                }
                            }
                        },
                    )
                }
                val current = _state.value.messageSearch
                if (current !is MatrixMessageSearchState.Searching || current.query != trimmed) return@launch
                _state.update {
                    it.copy(
                        messageSearch = if (hits.isEmpty()) {
                            MatrixMessageSearchState.Empty(trimmed)
                        } else {
                            MatrixMessageSearchState.Results(trimmed, hits)
                        },
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val current = _state.value.messageSearch
                if (current !is MatrixMessageSearchState.Searching || current.query != trimmed) return@launch
                _state.update {
                    it.copy(
                        messageSearch = MatrixMessageSearchState.Failed(
                            query = trimmed,
                            message = error.message
                                ?: app.getString(R.string.matrix_error_search),
                        ),
                    )
                }
            }
        }
    }

    private fun historyPager(): MatrixRoomHistoryPager? {
        sdkTimeline?.let { timeline ->
            return object : MatrixRoomHistoryPager {
                override fun currentMessages(): List<MatrixMessage> = timeline.messages.value

                override suspend fun loadOlderPage(): Boolean = timeline.loadOlderPage()
            }
        }
        return httpPager
    }

    fun clearMessageSearch() {
        searchJob?.cancel()
        _state.update { it.copy(messageSearch = MatrixMessageSearchState.Idle) }
    }

    fun focusMessage(eventId: String) {
        searchJob?.cancel()
        highlightJob?.cancel()
        _state.update {
            it.copy(
                messageSearch = MatrixMessageSearchState.Idle,
                highlightedEventId = eventId,
            )
        }
        highlightJob = viewModelScope.launch {
            delay(2_500)
            _state.update { current ->
                if (current.highlightedEventId == eventId) {
                    current.copy(highlightedEventId = null)
                } else {
                    current
                }
            }
        }
    }

    fun summarizeRoom() {
        val service = requireAiService(MatrixAiKind.SUMMARY) ?: return
        val context = MatrixAiPolicy.contextMessages(_state.value.messages)
        if (context.isEmpty()) {
            _state.update {
                it.copy(
                    aiDialog = MatrixAiDialog.Error(
                        kind = MatrixAiKind.SUMMARY,
                        message = app.getString(R.string.matrix_ai_summary_empty_room),
                    ),
                )
            }
            return
        }
        launchAi(MatrixAiKind.SUMMARY) {
            service.summarize(context).fold(
                onSuccess = { raw ->
                    val text = MatrixAiPolicy.nonBlankResult(raw)
                    _state.update {
                        it.copy(
                            aiDialog = if (text == null) {
                                MatrixAiDialog.Error(
                                    MatrixAiKind.SUMMARY,
                                    app.getString(R.string.matrix_ai_empty),
                                )
                            } else {
                                MatrixAiDialog.Text(MatrixAiKind.SUMMARY, text)
                            },
                        )
                    }
                },
                onFailure = { error -> showAiFailure(MatrixAiKind.SUMMARY, error) },
            )
        }
    }

    fun translateMessage(message: MatrixMessage, targetLanguage: String) {
        val service = requireAiService(MatrixAiKind.TRANSLATE) ?: return
        val source = MatrixAiPolicy.promptText(message)
        if (source.isEmpty()) {
            _state.update {
                it.copy(
                    aiDialog = MatrixAiDialog.Error(
                        MatrixAiKind.TRANSLATE,
                        app.getString(R.string.matrix_ai_empty),
                    ),
                )
            }
            return
        }
        launchAi(MatrixAiKind.TRANSLATE) {
            service.translate(source, targetLanguage).fold(
                onSuccess = { raw ->
                    val text = MatrixAiPolicy.nonBlankResult(raw)
                    _state.update {
                        it.copy(
                            aiDialog = if (text == null) {
                                MatrixAiDialog.Error(
                                    MatrixAiKind.TRANSLATE,
                                    app.getString(R.string.matrix_ai_empty),
                                )
                            } else {
                                MatrixAiDialog.Text(
                                    kind = MatrixAiKind.TRANSLATE,
                                    content = text,
                                    original = message.body,
                                )
                            },
                        )
                    }
                },
                onFailure = { error -> showAiFailure(MatrixAiKind.TRANSLATE, error) },
            )
        }
    }

    fun suggestReplies(anchor: MatrixMessage? = null) {
        val service = requireAiService(MatrixAiKind.REPLY) ?: return
        val context = MatrixAiPolicy.contextMessages(
            messages = _state.value.messages,
            anchorEventId = anchor?.eventId,
        )
        if (context.isEmpty()) {
            _state.update {
                it.copy(
                    aiDialog = MatrixAiDialog.Error(
                        MatrixAiKind.REPLY,
                        app.getString(R.string.matrix_ai_summary_empty_room),
                    ),
                )
            }
            return
        }
        launchAi(MatrixAiKind.REPLY) {
            service.suggestReplies(context).fold(
                onSuccess = { raw ->
                    val suggestions = MatrixAiPolicy.cleanSuggestions(raw)
                    _state.update {
                        it.copy(
                            aiDialog = if (suggestions.isEmpty()) {
                                MatrixAiDialog.Error(
                                    MatrixAiKind.REPLY,
                                    app.getString(R.string.matrix_ai_empty),
                                )
                            } else {
                                MatrixAiDialog.Suggestions(MatrixAiKind.REPLY, suggestions)
                            },
                        )
                    }
                },
                onFailure = { error -> showAiFailure(MatrixAiKind.REPLY, error) },
            )
        }
    }

    fun dismissAiDialog() {
        _state.update { it.copy(aiDialog = null) }
    }

    fun insertDraft(text: String) {
        _state.update { it.copy(draftInsert = text, aiDialog = null) }
    }

    fun consumeDraftInsert() {
        _state.update { it.copy(draftInsert = null) }
    }

    private fun requireAiService(kind: MatrixAiKind): com.maodouchat.feature.matrix.domain.MatrixAiService? {
        val service = MatrixAiServiceHolder.service
        val availability = service?.availability() ?: MatrixAiAvailability.UNAVAILABLE
        if (service == null || availability != MatrixAiAvailability.READY) {
            val message = when (availability) {
                MatrixAiAvailability.READY -> app.getString(R.string.matrix_ai_unavailable)
                MatrixAiAvailability.MISSING_PROVIDER ->
                    app.getString(R.string.matrix_ai_unavailable_provider)
                MatrixAiAvailability.CONSENT_REQUIRED ->
                    app.getString(R.string.matrix_ai_unavailable_consent)
                MatrixAiAvailability.UNAVAILABLE -> app.getString(R.string.matrix_ai_unavailable)
            }
            _state.update {
                it.copy(
                    aiAvailability = availability,
                    aiDialog = MatrixAiDialog.Error(kind, message),
                )
            }
            return null
        }
        _state.update { it.copy(aiAvailability = availability) }
        return service
    }

    private fun launchAi(kind: MatrixAiKind, block: suspend () -> Unit) {
        _state.update {
            it.copy(
                aiDialog = MatrixAiDialog.Loading(kind),
                errorMessage = null,
            )
        }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { block() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                showAiFailure(kind, error)
            }
        }
    }

    private fun showAiFailure(kind: MatrixAiKind, error: Throwable) {
        if (error is CancellationException) throw error
        val detail = error.message?.takeIf { it.isNotBlank() }
            ?: app.getString(R.string.matrix_ai_unavailable)
        _state.update {
            it.copy(
                aiDialog = MatrixAiDialog.Error(
                    kind = kind,
                    message = app.getString(R.string.matrix_ai_failed, detail),
                ),
            )
        }
    }

    fun toggleMute() {
        val room = _state.value.selectedRoom ?: return
        viewModelScope.launch {
            val current = runCatching { repository.notificationMode(room.roomId) }
                .getOrDefault(RoomNotificationMode.ALL_MESSAGES)
            val target = if (current == RoomNotificationMode.MUTE) {
                RoomNotificationMode.ALL_MESSAGES
            } else {
                RoomNotificationMode.MUTE
            }
            when (val result = repository.setRoomNotificationMode(room.roomId, target)) {
                is MatrixSdkResult.Success ->
                    _state.update { it.copy(roomMuted = target == RoomNotificationMode.MUTE) }
                is MatrixSdkResult.Failure ->
                    _state.update { it.copy(errorMessage = result.reason) }
            }
        }
    }

    fun send(text: String) {
        val snapshot = _state.value
        val session = snapshot.session ?: return
        val room = snapshot.selectedRoom ?: return
        if (snapshot.isSending || text.isBlank()) return
        _state.update { it.copy(isSending = true, errorMessage = null) }
        viewModelScope.launch {
            when (val result = repository.sendText(session, room.roomId, text)) {
                is MatrixSdkResult.Success -> {
                    _state.update { current ->
                        if (result.value != null) {
                            current.copy(messages = current.messages + result.value)
                        } else {
                            current
                        }
                    }
                }
                is MatrixSdkResult.Failure -> {
                    _state.update {
                        it.copy(errorMessage = result.reason)
                    }
                }
            }
            _state.update { it.copy(isSending = false) }
        }
    }

    fun sendAttachment(uri: Uri, displayNameHint: String?, mimeTypeHint: String?) {
        val snapshot = _state.value
        snapshot.session ?: return
        val room = snapshot.selectedRoom ?: return
        if (snapshot.isUploading || snapshot.isSending) return
        _state.update { it.copy(isUploading = true, errorMessage = null) }
        viewModelScope.launch {
            val prepared = runCatching { prepareAttachment(uri, displayNameHint, mimeTypeHint) }.getOrNull()
            if (prepared == null) {
                _state.update {
                    it.copy(
                        isUploading = false,
                        errorMessage = app.getString(R.string.matrix_error_attachment_read),
                    )
                }
                return@launch
            }
            if (prepared is PreparedAttachment.Invalid) {
                _state.update { it.copy(isUploading = false, errorMessage = prepared.reason) }
                return@launch
            }
            val attachment = (prepared as PreparedAttachment.Ready).attachment
            try {
                when (val result = transfer.upload(room.roomId, attachment)) {
                    MatrixUploadResult.Uploaded -> Unit
                    is MatrixUploadResult.Rejected ->
                        _state.update { it.copy(errorMessage = result.reason) }
                    is MatrixUploadResult.Failed ->
                        _state.update { it.copy(errorMessage = result.reason) }
                }
            } finally {
                runCatching {
                    val uploaded = File(attachment.path)
                    uploaded.delete()
                    uploaded.parentFile?.delete()
                }
                _state.update { it.copy(isUploading = false) }
            }
        }
    }

    fun createRoom(name: String, inviteUserId: String?, encrypt: Boolean) {
        val session = _state.value.session ?: return
        if (_state.value.isCreatingRoom) return
        _state.update { it.copy(isCreatingRoom = true, errorMessage = null) }
        viewModelScope.launch {
            if (!repository.isSdkConnected(session)) {
                _state.update {
                    it.copy(
                        isCreatingRoom = false,
                        errorMessage = app.getString(R.string.matrix_error_create_requires_sdk),
                    )
                }
                return@launch
            }
            if (!encrypt) {
                _state.update {
                    it.copy(
                        isCreatingRoom = false,
                        errorMessage = app.getString(R.string.matrix_error_only_encrypted_rooms),
                    )
                }
                return@launch
            }
            when (val result = repository.createEncryptedRoom(name, inviteUserId)) {
                is MatrixSdkResult.Success -> {
                    _state.update { it.copy(isCreatingRoom = false) }
                    pendingRoomId = result.value.roomId
                }
                is MatrixSdkResult.Failure -> {
                    _state.update { it.copy(isCreatingRoom = false, errorMessage = result.reason) }
                }
            }
        }
    }

    fun invite(roomId: String, userId: String) {
        if (userId.isBlank()) return
        viewModelScope.launch {
            when (val result = repository.invite(roomId, userId.trim())) {
                is MatrixSdkResult.Failure ->
                    _state.update { it.copy(errorMessage = result.reason) }
                is MatrixSdkResult.Success -> Unit
            }
        }
    }

    fun acceptInvite(roomId: String) {
        viewModelScope.launch {
            when (val result = repository.acceptInvite(roomId)) {
                is MatrixSdkResult.Failure ->
                    _state.update { it.copy(errorMessage = result.reason) }
                is MatrixSdkResult.Success -> Unit
            }
        }
    }

    fun openViewer(message: MatrixMessage) {
        val url = message.mediaUrl ?: return
        if (message.kind != com.maodouchat.feature.matrix.domain.MatrixMessageKind.IMAGE) return
        viewModelScope.launch {
            when (val result = transfer.download(url)) {
                is MatrixDownloadResult.Downloaded -> {
                    _state.update {
                        it.copy(viewer = MatrixImageViewer(message.fileName ?: "image", result.bytes))
                    }
                }
                MatrixDownloadResult.Empty,
                MatrixDownloadResult.TooLarge,
                -> _state.update {
                    it.copy(errorMessage = app.getString(R.string.matrix_error_image_download))
                }
                is MatrixDownloadResult.Failed ->
                    _state.update { it.copy(errorMessage = result.reason) }
            }
        }
    }

    fun closeViewer() {
        _state.update { it.copy(viewer = null) }
    }

    suspend fun thumbnail(url: String): ByteArray? = repository.thumbnail(url)

    fun requestVerification() {
        viewModelScope.launch {
            when (val result = repository.requestDeviceVerification()) {
                is MatrixSdkResult.Failure ->
                    _state.update { it.copy(errorMessage = result.reason) }
                is MatrixSdkResult.Success -> Unit
            }
        }
    }

    fun acceptVerification() {
        viewModelScope.launch {
            repository.acceptVerification()
            repository.startSasVerification()
        }
    }

    fun approveVerification() {
        viewModelScope.launch { repository.approveVerification() }
    }

    fun cancelVerification() {
        viewModelScope.launch { repository.cancelVerification() }
    }

    fun logout() {
        val session = _state.value.session ?: return
        syncJob?.cancel()
        roomJob?.cancel()
        searchJob?.cancel()
        highlightJob?.cancel()
        MatrixRuntimeHooks.openRoomId = null
        MatrixRuntimeHooks.stop(app)
        viewModelScope.launch {
            runCatching { repository.logout(session) }
            _state.value = MatrixUiState()
        }
    }

    private fun connect(session: MatrixSession, force: Boolean = false) {
        syncJob?.cancel()
        syncJob = viewModelScope.launch {
            _state.update { it.copy(isLoading = true, errorMessage = null) }
            val connected = if (force) {
                repository.connect(session)
            } else {
                repository.connect(session)
            }
            when (connected) {
                is MatrixSdkResult.Success -> {
                    _state.update {
                        it.copy(
                            backend = MatrixSyncBackend.SDK,
                            isLoading = false,
                            syncStatus = app.getString(R.string.matrix_status_sdk_syncing),
                        )
                    }
                    launch {
                        repository.sdkRooms().collect { rooms ->
                            applyRooms(rooms)
                        }
                    }
                    launch {
                        while (isActive) {
                            val matrixSyncState = com.maodouchat.feature.matrix.data.MatrixRustSdk
                                .syncState.value
                            _state.update {
                                it.copy(
                                    syncStatus = when (matrixSyncState) {
                                        MatrixSyncState.SYNCING ->
                                            app.getString(R.string.matrix_status_sdk_syncing)
                                        MatrixSyncState.OFFLINE ->
                                            app.getString(R.string.matrix_status_offline)
                                        MatrixSyncState.ERROR ->
                                            app.getString(R.string.matrix_status_sync_error)
                                        MatrixSyncState.IDLE ->
                                            app.getString(R.string.matrix_status_preparing)
                                    },
                                )
                            }
                            delay(1_000)
                        }
                    }
                }
                is MatrixSdkResult.Failure -> {
                    _state.update {
                        it.copy(
                            backend = MatrixSyncBackend.HTTP_FALLBACK,
                            syncStatus = app.getString(R.string.matrix_status_http),
                        )
                    }
                    loadHttpRooms(session)
                }
            }
        }
    }

    private suspend fun loadHttpRooms(session: MatrixSession) {
        runCatching { repository.httpRooms(session) }
            .onSuccess { rooms ->
                applyRooms(rooms)
                _state.update { it.copy(isLoading = false, isSyncing = false) }
            }
            .onFailure { error ->
                _state.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = error.message ?: app.getString(R.string.matrix_error_sync),
                        syncStatus = app.getString(R.string.matrix_status_sync_failed),
                    )
                }
            }
    }

    private fun applyRooms(rooms: List<MatrixRoomSummary>) {
        _state.update { current ->
            val selected = current.selectedRoom?.let { old ->
                rooms.firstOrNull { it.roomId == old.roomId } ?: old
            }
            current.copy(
                rooms = rooms,
                selectedRoom = selected,
                isLoading = false,
                isSyncing = false,
            )
        }
        val pending = pendingRoomId
        if (pending != null) {
            val room = rooms.firstOrNull { it.roomId == pending }
            if (room != null) {
                pendingRoomId = null
                openRoom(room)
            }
        }
    }

    private sealed interface PreparedAttachment {
        data class Ready(val attachment: MatrixAttachment) : PreparedAttachment
        data class Invalid(val reason: String) : PreparedAttachment
    }

    private suspend fun prepareAttachment(
        uri: Uri,
        displayNameHint: String?,
        mimeTypeHint: String?,
    ): PreparedAttachment = withContext(Dispatchers.IO) {
        val resolver = app.contentResolver
        val name = displayNameHint
            ?.takeIf { it.isNotBlank() }
            ?: queryDisplayName(resolver, uri)
            ?: "attachment-${System.currentTimeMillis()}"
        val mime = mimeTypeHint
            ?.takeIf { it.isNotBlank() }
            ?: resolver.getType(uri)
            ?: guessMime(name)
        val kind = if (mime.startsWith("image/")) {
            MatrixAttachment.Kind.IMAGE
        } else {
            MatrixAttachment.Kind.FILE
        }
        val outRoot = File(app.cacheDir, "matrix-outbox").apply { mkdirs() }
        val outDir = File(outRoot, UUID.randomUUID().toString()).apply { mkdirs() }
        val safeName = name.replace(Regex("[^A-Za-z0-9._-]"), "_").takeLast(80).ifBlank { "attachment" }
        val target = File(outDir, safeName)
        resolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        } ?: return@withContext PreparedAttachment.Invalid(
            app.getString(R.string.matrix_error_attachment_read),
        )
        val validation = MatrixAttachmentPolicy.validate(
            fileName = name,
            mimeType = mime,
            size = target.length(),
            kind = kind,
        )
        if (validation !is MatrixAttachmentValidation.Valid) {
            target.delete()
            val message = when (validation) {
                is MatrixAttachmentValidation.TooLarge -> app.getString(
                    R.string.matrix_attachment_too_large,
                    MatrixAttachmentPolicy.formatBytes(validation.size),
                    MatrixAttachmentPolicy.formatBytes(validation.limit),
                )
                MatrixAttachmentValidation.Empty ->
                    app.getString(R.string.matrix_attachment_empty)
                is MatrixAttachmentValidation.UnsupportedImage -> app.getString(
                    R.string.matrix_attachment_unsupported_image,
                    validation.mimeType.ifBlank { app.getString(R.string.matrix_attachment_unknown_type) },
                )
                MatrixAttachmentValidation.Valid ->
                    app.getString(R.string.matrix_error_attachment_read)
            }
            return@withContext PreparedAttachment.Invalid(message)
        }
        val dimensions = if (kind == MatrixAttachment.Kind.IMAGE) {
            BitmapFactory.Options().apply { inJustDecodeBounds = true }.also {
                BitmapFactory.decodeFile(target.absolutePath, it)
            }
        } else {
            null
        }
        PreparedAttachment.Ready(
            MatrixAttachment(
                path = target.absolutePath,
                fileName = name,
                mimeType = mime,
                size = target.length(),
                width = dimensions?.outWidth?.takeIf { it > 0 },
                height = dimensions?.outHeight?.takeIf { it > 0 },
                kind = kind,
            ),
        )
    }

    private fun queryDisplayName(resolver: ContentResolver, uri: Uri): String? {
        return runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }

    private fun guessMime(name: String): String {
        return when (name.substringAfterLast('.', "").lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "heic", "heif" -> "image/heic"
            "pdf" -> "application/pdf"
            "txt" -> "text/plain"
            else -> "application/octet-stream"
        }
    }
}
