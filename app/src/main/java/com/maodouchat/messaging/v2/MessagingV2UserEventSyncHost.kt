package com.maodouchat.messaging.v2

import android.util.Log
import com.maodouchat.core.realtime.SyncCoordinator
import com.maodouchat.core.realtime.SyncEventListener
import com.maodouchat.domain.groups.ChannelPublisherSyncPolicy
import com.maodouchat.sync.AppSyncEventListener
import java.util.concurrent.atomic.AtomicBoolean

internal class MessagingV2UserEventSyncHost(
    private val coordinatorFactory: (ownerUserId: String, listener: SyncEventListener) -> SyncCoordinator,
    private val onInvalidateConversationSnapshot: (ownerUserId: String, conversationId: String) -> Unit,
    private val onChannelComment: (conversationId: String) -> Unit,
    private val onChannelPublisherSettings: (ownerUserId: String, channelId: String, eventVersion: Long?) -> Unit,
    private val logDebug: (String) -> Unit = { message -> Log.d(TAG, message) },
    private val logWarn: (String, Throwable) -> Unit = { message, error -> Log.w(TAG, message, error) },
) {
    private data class ActiveCoordinator(
        val ownerUserId: String,
        val coordinator: SyncCoordinator,
        val wakeInboxRequested: AtomicBoolean,
    )

    private val lock = Any()
    private var active: ActiveCoordinator? = null

    fun recordServerPtsHint(ownerUserId: String, pts: Long) {
        if (ownerUserId.isBlank()) return
        coordinatorFor(ownerUserId).coordinator.recordServerPtsHint(pts)
    }

    suspend fun syncOnce(ownerUserId: String, token: String): Boolean {
        val current = coordinatorFor(ownerUserId)
        current.wakeInboxRequested.set(false)
        return try {
            current.coordinator.syncOnce(token).exceptionOrNull()?.let { throw it }
            current.wakeInboxRequested.getAndSet(false)
        } catch (error: Throwable) {
            current.wakeInboxRequested.set(false)
            throw error
        }
    }

    fun reset() {
        synchronized(lock) {
            active?.wakeInboxRequested?.set(false)
            active = null
        }
    }

    private fun coordinatorFor(ownerUserId: String): ActiveCoordinator = synchronized(lock) {
        val current = active
        if (current != null && current.ownerUserId == ownerUserId) {
            return current
        }
        val wakeInboxRequested = AtomicBoolean(false)
        val listener = AppSyncEventListener(
            onWakeInbox = { wakeInboxRequested.set(true) },
            onConversationEvent = { event ->
                event.conversationId?.takeIf(String::isNotBlank)?.let { conversationId ->
                    onInvalidateConversationSnapshot(ownerUserId, conversationId)
                }
            },
            onChannelCommentEvent = { event ->
                event.conversationId?.takeIf(String::isNotBlank)?.let { conversationId ->
                    onInvalidateConversationSnapshot(ownerUserId, conversationId)
                    onChannelComment(conversationId)
                }
            },
            onChannelPublisherSettingsEvent = { event ->
                event.conversationId?.takeIf(String::isNotBlank)?.let { conversationId ->
                    val eventVersion = ChannelPublisherSyncPolicy.parseEventVersion(event.payloadRef)
                    onChannelPublisherSettings(ownerUserId, conversationId, eventVersion)
                }
            },
            logDebug = logDebug,
            logWarn = logWarn,
        )
        ActiveCoordinator(
            ownerUserId = ownerUserId,
            coordinator = coordinatorFactory(ownerUserId, listener),
            wakeInboxRequested = wakeInboxRequested,
        ).also { active = it }
    }

    private companion object {
        const val TAG = "MessagingV2SyncHost"
    }
}
