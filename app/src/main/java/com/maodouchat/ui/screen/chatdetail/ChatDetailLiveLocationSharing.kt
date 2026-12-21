package com.maodouchat.ui.screen.chatdetail

import androidx.lifecycle.viewModelScope
import com.maodouchat.R
import com.maodouchat.core.model.beginSend
import com.maodouchat.core.model.endSend
import com.maodouchat.domain.messaging.LocationPayload
import com.maodouchat.domain.messaging.LocationException
import com.maodouchat.domain.messaging.LocationFailureKind
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.LiveLocationPolicy
import com.maodouchat.domain.messaging.LocationPayloadPolicy
import com.maodouchat.domain.messaging.locationFailureKind
import com.maodouchat.security.BackgroundSessionGate
import com.maodouchat.session.AppRuntime
import com.maodouchat.util.LocationProvider
import com.maodouchat.util.RuntimeFlags
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal fun liveLocationFailureKind(error: Throwable): LocationFailureKind =
    locationFailureKind((error as? LocationException)?.failure)

internal fun ChatDetailViewModel.liveLocationFailureText(error: Throwable): String =
    when (liveLocationFailureKind(error)) {
        LocationFailureKind.PERMISSION_REQUIRED -> text(R.string.location_error_permission)
        LocationFailureKind.SERVICES_DISABLED -> text(R.string.location_error_services_disabled)
        LocationFailureKind.UNAVAILABLE, LocationFailureKind.UNKNOWN -> text(R.string.location_error_unavailable)
    }

fun ChatDetailViewModel.sendLiveLocation(durationMs: Long = LiveLocationPolicy.DURATION_OPTIONS_MS.first()) {
    if (!RuntimeFlags.isEnabled(getApplication(), RuntimeFlags.LIVE_LOCATION)) {
        _uiState.update { it.copy(groupEncryptionWarning = text(R.string.live_location_disabled)) }
        return
    }
    viewModelScope.launch {
        val locOwnerUserId = currentUserId
        if (token.isBlank() || locOwnerUserId.isBlank()) {
            _uiState.update {
                it.copy(groupEncryptionWarning = text(R.string.error_session_expired))
            }
            return@launch
        }
        _uiState.update { it.beginSend().copy(groupEncryptionWarning = null) }
        try {
            if (!BackgroundSessionGate.mayContinue(
                expectedUserId = locOwnerUserId,
            )
            ) {
                _uiState.update { it.copy(groupEncryptionWarning = text(R.string.error_session_expired)) }
                return@launch
            }
            LocationProvider.currentLocation(getApplication()).fold(
                onSuccess = { location ->
                    if (!BackgroundSessionGate.mayContinue(
                        expectedUserId = locOwnerUserId,
                    )
                    ) {
                        _uiState.update { it.copy(groupEncryptionWarning = text(R.string.error_session_expired)) }
                        return@fold
                    }
                    val now = System.currentTimeMillis()
                    val sessionId = "live_" + UUID.randomUUID().toString().replace("-", "").take(12)
                    val until = now + durationMs.coerceIn(
                        LiveLocationPolicy.DURATION_OPTIONS_MS.first(),
                        LiveLocationPolicy.DURATION_OPTIONS_MS.last()
                    )
                    val payload = LocationPayloadPolicy.live(
                        latitude = location.latitude,
                        longitude = location.longitude,
                        accuracy = location.accuracy,
                        hasAccuracy = location.hasAccuracy(),
                        time = location.time,
                        now = now,
                        label = text(R.string.chat_live_location_send),
                        liveUntil = until,
                        sessionId = sessionId
                    )
                    val content = Json.encodeToString(
                        LocationPayload.serializer(),
                        payload
                    )
                    // sendInlineContent 同步递增自己的 pendingSendCount，finally 随即释放本协程计数，交接无闪烁。
                    val messageId = sendInlineContent(
                        content,
                        MessageType.LOCATION,
                        text(R.string.message_preview_live_location)
                    ) ?: return@fold
                    lastLiveLocationPayload = payload
                    _uiState.update {
                        it.copy(
                            activeLiveLocationMessageId = messageId,
                            activeLiveLocationSessionId = sessionId,
                            activeLiveLocationUntil = until
                        )
                    }
                    startLiveLocationUpdates(messageId, sessionId, until)
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            groupEncryptionWarning = liveLocationFailureText(err)
                        )
                    }
                }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _uiState.update {
                it.copy(groupEncryptionWarning = liveLocationFailureText(e))
            }
        } finally {
            _uiState.update { it.endSend() }
        }
    }
}

fun ChatDetailViewModel.stopLiveLocationSharing(notifyPeer: Boolean = true) {
    // GPS callbacks may run on main looper; null-out first to avoid double-cancel races.
    val cancel = liveLocationCancel
    liveLocationCancel = null
    val job = liveLocationJob
    liveLocationJob = null
    val state = _uiState.value
    val messageId = state.activeLiveLocationMessageId
    val stoppedAt = System.currentTimeMillis()
    val terminalPayload = lastLiveLocationPayload
        ?.takeIf { it.sessionId == state.activeLiveLocationSessionId }
        ?.copy(capturedAt = stoppedAt, liveUntil = stoppedAt)
    lastLiveLocationPayload = null
    runCatching { cancel?.invoke() }
    job?.cancel()
    _uiState.update {
        it.copy(
            activeLiveLocationMessageId = null,
            activeLiveLocationSessionId = null,
            activeLiveLocationUntil = null
        )
    }
    if (notifyPeer && messageId != null && terminalPayload != null) {
        // 终态更新改走 applicationScope，此前依赖 viewModelScope，在
        // onCleared 路径（viewModelScope 已取消）下终态被丢弃，对端地图持续显示
        // live 位置直到原始过期时间。协程内引用仅用于网络发送，完成后即释放。
        AppRuntime.applicationScope.launch {
            updateLiveLocationMessage(messageId, terminalPayload)
        }
    }
}
