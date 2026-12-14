package com.maodouchat.feature.matrix.ui

import android.app.Application
import android.content.ContentResolver
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.maodouchat.feature.matrix.data.HttpMatrixApi
import com.maodouchat.feature.matrix.data.MatrixRepository
import com.maodouchat.feature.matrix.data.MatrixSdkTimeline
import com.maodouchat.feature.matrix.data.MatrixVerificationState
import com.maodouchat.feature.matrix.domain.MatrixAttachment
import com.maodouchat.feature.matrix.domain.MatrixAttachmentPolicy
import com.maodouchat.feature.matrix.domain.MatrixAttachmentTransfer
import com.maodouchat.feature.matrix.domain.MatrixAttachmentValidation
import com.maodouchat.feature.matrix.domain.MatrixDownloadResult
import com.maodouchat.feature.matrix.domain.MatrixLoginResult
import com.maodouchat.feature.matrix.domain.MatrixMessage
import com.maodouchat.feature.matrix.domain.MatrixRoomSummary
import com.maodouchat.feature.matrix.domain.MatrixRuntimeHooks
import com.maodouchat.feature.matrix.domain.MatrixSdkResult
import com.maodouchat.feature.matrix.domain.MatrixSession
import com.maodouchat.feature.matrix.domain.MatrixSessionStore
import com.maodouchat.feature.matrix.domain.MatrixSyncBackend
import com.maodouchat.feature.matrix.domain.MatrixUploadResult
import java.io.File
import java.util.UUID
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
    val syncStatus: String = "未同步",
    val backend: MatrixSyncBackend = MatrixSyncBackend.SDK,
    val roomMuted: Boolean = false,
    val verification: MatrixVerificationState = MatrixVerificationState.Idle,
    val viewer: MatrixImageViewer? = null,
)

class MatrixViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application
    private val repository = MatrixRepository(
        context = application,
        api = HttpMatrixApi(),
        sessionStore = MatrixSessionStore(application),
    )
    private val _state = MutableStateFlow(MatrixUiState())
    val state: StateFlow<MatrixUiState> = _state.asStateFlow()
    private val transfer = MatrixAttachmentTransfer(
        uploader = repository::sendAttachment,
        downloader = repository::fullMedia,
    )

    private var syncJob: Job? = null
    private var roomJob: Job? = null
    private var pendingRoomId: String? = null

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
        MatrixRuntimeHooks.openRoomId = room.roomId
        _state.update { current ->
            current.copy(
                selectedRoom = room,
                messages = emptyList(),
                isLoading = true,
                errorMessage = null,
                backend = current.session?.let(repository::backendFor) ?: current.backend,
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
        timeline.subscribe()
        _state.update { it.copy(isLoading = false, backend = MatrixSyncBackend.SDK) }
        timeline.messages.collect { messages ->
            _state.update { it.copy(messages = messages, isLoading = false) }
        }
    }

    private suspend fun loadHttpMessages(session: MatrixSession, room: MatrixRoomSummary) {
        runCatching { repository.httpMessages(session, room.roomId) }
            .onSuccess { messages ->
                _state.update { it.copy(messages = messages, isLoading = false) }
            }
            .onFailure { error ->
                _state.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = error.message ?: "加载消息失败",
                    )
                }
            }
    }

    fun closeRoom() {
        roomJob?.cancel()
        roomJob = null
        MatrixRuntimeHooks.openRoomId = null
        _state.update {
            it.copy(selectedRoom = null, messages = emptyList(), roomMuted = false, errorMessage = null)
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
                _state.update { it.copy(isUploading = false, errorMessage = "无法读取附件") }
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
                        errorMessage = "HTTP 降级模式不支持创建加密房间",
                    )
                }
                return@launch
            }
            if (!encrypt) {
                _state.update {
                    it.copy(isCreatingRoom = false, errorMessage = "本阶段只创建加密房间")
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
                -> _state.update { it.copy(errorMessage = "图片下载失败") }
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
                            syncStatus = "SDK 同步中",
                        )
                    }
                    launch {
                        repository.sdkRooms().collect { rooms ->
                            applyRooms(rooms)
                        }
                    }
                    launch {
                        while (isActive) {
                            _state.update {
                                it.copy(
                                    syncStatus = com.maodouchat.feature.matrix.data.MatrixRustSdk
                                        .syncStatusText.value,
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
                            syncStatus = "HTTP 降级",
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
                        errorMessage = error.message ?: "同步失败",
                        syncStatus = "同步失败",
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
        } ?: return@withContext PreparedAttachment.Invalid("无法打开附件")
        val validation = MatrixAttachmentPolicy.validate(
            fileName = name,
            mimeType = mime,
            size = target.length(),
            kind = kind,
        )
        if (validation !is MatrixAttachmentValidation.Valid) {
            target.delete()
            return@withContext PreparedAttachment.Invalid(
                MatrixAttachmentPolicy.errorMessage(validation) ?: "附件不可用",
            )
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
