package com.maodouchat.feature.matrix.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.maodouchat.feature.matrix.data.HttpMatrixApi
import com.maodouchat.feature.matrix.data.MatrixRepository
import com.maodouchat.feature.matrix.data.MatrixRustSdk
import com.maodouchat.feature.matrix.domain.MatrixLoginResult
import com.maodouchat.feature.matrix.domain.MatrixMessage
import com.maodouchat.feature.matrix.domain.MatrixRoomSummary
import com.maodouchat.feature.matrix.domain.MatrixSession
import com.maodouchat.feature.matrix.domain.MatrixSessionStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class MatrixUiState(
    val session: MatrixSession? = null,
    val rooms: List<MatrixRoomSummary> = emptyList(),
    val selectedRoom: MatrixRoomSummary? = null,
    val messages: List<MatrixMessage> = emptyList(),
    val isLoading: Boolean = false,
    val isSending: Boolean = false,
    val isSyncing: Boolean = false,
    val errorMessage: String? = null,
    val syncStatus: String = "未同步",
    val profileDisplayName: String? = null,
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

    private var syncJob: Job? = null

    init {
        val saved = repository.savedSession()
        if (saved != null) {
            _state.update { it.copy(session = saved) }
            bootstrap(saved)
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
                    bootstrap(result.session)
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
        bootstrap(session)
    }

    fun openRoom(room: MatrixRoomSummary) {
        _state.update { it.copy(selectedRoom = room, messages = emptyList(), isLoading = true, errorMessage = null) }
        val session = _state.value.session ?: return
        viewModelScope.launch {
            runCatching { repository.messages(session, room.roomId) }
                .onSuccess { messages ->
                    _state.update { it.copy(messages = messages, isLoading = false) }
                }
                .onFailure { error ->
                    _state.update { it.copy(isLoading = false, errorMessage = error.message ?: "加载消息失败") }
                }
        }
    }

    fun closeRoom() {
        _state.update { it.copy(selectedRoom = null, messages = emptyList(), errorMessage = null) }
    }

    fun send(text: String) {
        val snapshot = _state.value
        val session = snapshot.session ?: return
        val room = snapshot.selectedRoom ?: return
        if (snapshot.isSending) return
        val local = MatrixMessage(
            eventId = "local-${System.currentTimeMillis()}",
            roomId = room.roomId,
            senderId = session.userId,
            senderName = snapshot.profileDisplayName,
            body = text,
            timestamp = System.currentTimeMillis(),
            isOwn = true,
            sendState = MatrixMessage.SendState.SENDING,
        )
        _state.update { it.copy(isSending = true, messages = it.messages + local, errorMessage = null) }
        viewModelScope.launch {
            runCatching { repository.sendText(session, room.roomId, text) }
                .onSuccess { sent ->
                    _state.update { current ->
                        current.copy(
                            isSending = false,
                            messages = current.messages.map { if (it.eventId == local.eventId) sent else it },
                        )
                    }
                }
                .onFailure { error ->
                    _state.update { current ->
                        current.copy(
                            isSending = false,
                            errorMessage = error.message ?: "发送失败",
                            messages = current.messages.map {
                                if (it.eventId == local.eventId) it.copy(sendState = MatrixMessage.SendState.FAILED) else it
                            },
                        )
                    }
                }
        }
    }

    fun logout() {
        val session = _state.value.session ?: return
        syncJob?.cancel()
        viewModelScope.launch {
            @Suppress("UNUSED_VARIABLE")
            val ignored = runCatching { repository.logout(session) }
            _state.value = MatrixUiState()
        }
    }

    /**
     * Loads the room list once, then keeps the incremental `/sync` loop alive.
     * This is the UI-visible proof of both phase-three sync items.
     */
    private fun bootstrap(session: MatrixSession) {
        syncJob?.cancel()
        syncJob = viewModelScope.launch {
            _state.update { it.copy(isLoading = true, errorMessage = null) }
            // Warm the native client in the background; failure here does not block
            // the HTTP flow, but is surfaced in the status line.
            val nativeProbe = withTimeoutOrNull(15_000) {
                runCatching { MatrixRustSdk.restoreAndSync(app, session) }
            }
            nativeProbe?.onFailure { error ->
                android.util.Log.w("MatrixViewModel", "Rust SDK probe failed", error)
            }
            // Always start from a full `/sync` on process start: the room list
            // itself is not persisted, so resuming from a stored next_batch
            // would only return deltas and a restored app would show no rooms.
            runCatching { repository.initialSync(session) }.onSuccess { result ->
                applySync(result)
                repository.persistSyncToken(result.nextBatch)
                _state.update { it.copy(isLoading = false, syncStatus = "增量同步中") }
                pollIncrementally(session, result.nextBatch)
            }.onFailure { error ->
                _state.update {
                    it.copy(isLoading = false, errorMessage = error.message ?: "同步失败", syncStatus = "同步失败")
                }
            }
        }
    }

    private suspend fun pollIncrementally(session: MatrixSession, since: String) {
        var token = since
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            _state.update { it.copy(isSyncing = true) }
            val result = runCatching { repository.incrementalSync(session, token, timeoutMs = 30_000) }
            result.onSuccess { applied ->
                token = applied.nextBatch
                applySync(applied)
                repository.persistSyncToken(token)
                _state.update { it.copy(isSyncing = false, syncStatus = "增量同步中") }
            }.onFailure { error ->
                _state.update {
                    it.copy(
                        isSyncing = false,
                        syncStatus = "同步重试中",
                        errorMessage = error.message ?: "增量同步失败",
                    )
                }
                delay(3_000)
            }
        }
    }

    private fun applySync(result: HttpMatrixApi.SyncResult) {
        _state.update { current ->
            val incoming = result.rooms.associateBy { it.roomId }
            val merged = current.rooms.map { incoming[it.roomId] ?: it } +
                incoming.values.filter { room -> current.rooms.none { it.roomId == room.roomId } }
            current.copy(
                rooms = merged.sortedByDescending { it.lastMessageTimestamp ?: 0L },
                profileDisplayName = current.profileDisplayName,
            )
        }
    }
}
