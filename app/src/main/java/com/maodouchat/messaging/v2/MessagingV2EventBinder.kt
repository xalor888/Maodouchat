package com.maodouchat.messaging.v2

import com.maodouchat.core.model.WebSocketEvent
import com.maodouchat.core.realtime.RealtimeConnectionState
import com.maodouchat.core.realtime.RealtimeEventDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect

internal sealed interface MessagingV2TransportSignal {
    data class Wake(val serverPts: Long? = null) : MessagingV2TransportSignal
    data class GroupRevisionChanged(val chatId: String) : MessagingV2TransportSignal
    data object Connected : MessagingV2TransportSignal
}

internal fun bindMessagingV2Events(
    registrar: MessagingV2RuntimeJobRegistrar,
    generation: Long,
    realtimeDispatcher: RealtimeEventDispatcher?,
    webSocketEvents: Flow<WebSocketEvent>,
    isActiveGeneration: (Long) -> Boolean,
    currentOwnerUserId: () -> String?,
    onServerPtsHint: (ownerUserId: String, pts: Long) -> Unit,
    onSync: suspend (generation: Long) -> Unit,
    onGroupRevisionChanged: (chatId: String) -> Unit,
    onConnected: () -> Unit,
) {
    suspend fun handle(signal: MessagingV2TransportSignal) {
        if (!isActiveGeneration(generation)) return
        when (signal) {
            is MessagingV2TransportSignal.Wake -> {
                signal.serverPts?.let { pts ->
                    currentOwnerUserId()?.takeIf(String::isNotBlank)?.let { owner ->
                        onServerPtsHint(owner, pts)
                    }
                }
                onSync(generation)
            }
            is MessagingV2TransportSignal.GroupRevisionChanged ->
                onGroupRevisionChanged(signal.chatId)
            MessagingV2TransportSignal.Connected ->
                onConnected()
        }
    }

    if (realtimeDispatcher != null) {
        registrar.launch {
            realtimeDispatcher.wakeEvents.collect { wake ->
                handle(MessagingV2TransportSignal.Wake(wake.serverPts))
            }
        }
        registrar.launch {
            realtimeDispatcher.groupRevisionEvents.collect { event ->
                handle(MessagingV2TransportSignal.GroupRevisionChanged(event.chatId))
            }
        }
        registrar.launch {
            realtimeDispatcher.connectionState.collect { state ->
                if (state == RealtimeConnectionState.CONNECTED) {
                    handle(MessagingV2TransportSignal.Connected)
                }
            }
        }
        return
    }

    registrar.launch {
        webSocketEvents.collect { event ->
            val signal = when (event) {
                is WebSocketEvent.InboxAvailableV2 -> MessagingV2TransportSignal.Wake()
                is WebSocketEvent.InboxAvailableV2WithPts -> MessagingV2TransportSignal.Wake(event.pts)
                is WebSocketEvent.GroupRevisionChanged ->
                    MessagingV2TransportSignal.GroupRevisionChanged(event.chatId)
                is WebSocketEvent.Connected ->
                    if (event.success) MessagingV2TransportSignal.Connected else null
                else -> null
            }
            if (signal != null) {
                handle(signal)
            }
        }
    }
}
