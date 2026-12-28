package com.maodouchat.util

import android.content.Context
import androidx.core.content.edit
import com.maodouchat.domain.groups.ChannelPublisherJsonPolicy
import com.maodouchat.domain.groups.ChannelPublisherSettings
import com.maodouchat.domain.groups.ChannelPublisherSyncEntry
import com.maodouchat.domain.groups.ChannelPublisherSyncPolicy
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

data class ChannelPublisherSettingsChange(
    val userId: String,
    val channelId: String?,
)

/**
 * Per-account, per-channel offline-first storage for post author signature display settings
 * and cross-device sync metadata.
 *
 * Legacy JSON entries without sync metadata are automatically decoded as pending uploads
 * (`syncedVersion = 0`, `dirty = !settings.isDefault`).
 */
object ChannelPublisherPreferences {
    private const val PREFS_NAME = "channel_publisher_prefs"
    private val _changes = MutableSharedFlow<ChannelPublisherSettingsChange>(
        extraBufferCapacity = 32,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    val changes: SharedFlow<ChannelPublisherSettingsChange> = _changes.asSharedFlow()

    fun getSettings(context: Context, chatId: String): ChannelPublisherSettings {
        return getSyncEntry(context, chatId).settings
    }

    fun getSyncEntry(
        context: Context,
        chatId: String,
        userId: String? = currentUserId(context),
    ): ChannelPublisherSyncEntry {
        val cleanChatId = chatId.trim()
        val cleanUserId = userId?.trim().orEmpty()
        if (cleanChatId.isEmpty() || cleanUserId.isEmpty()) return ChannelPublisherSyncEntry()
        val raw = userScopedPrefs(context, PREFS_NAME)
            .getString(chatKey(cleanUserId, cleanChatId), null)
            ?: return ChannelPublisherSyncEntry()
        return ChannelPublisherJsonPolicy.decodeSyncEntry(raw)
    }

    fun setSettings(context: Context, chatId: String, settings: ChannelPublisherSettings) {
        val cleanChatId = chatId.trim()
        if (cleanChatId.isEmpty()) return
        val userId = currentUserId(context) ?: return
        val current = getSyncEntry(context, cleanChatId, userId)
        val updated = ChannelPublisherSyncPolicy.recordLocalChange(
            current = current,
            next = settings,
            nowMs = System.currentTimeMillis(),
        )
        setSyncEntry(context, cleanChatId, updated, userId)
    }

    fun setSyncEntry(
        context: Context,
        chatId: String,
        entry: ChannelPublisherSyncEntry,
        userId: String? = currentUserId(context),
    ) {
        val cleanChatId = chatId.trim()
        val cleanUserId = userId?.trim().orEmpty()
        if (cleanChatId.isEmpty() || cleanUserId.isEmpty()) return
        val key = chatKey(cleanUserId, cleanChatId)
        userScopedPrefs(context, PREFS_NAME).edit {
            if (entry.isEphemeralDefault) {
                remove(key)
            } else {
                putString(key, ChannelPublisherJsonPolicy.encodeSyncEntry(entry))
            }
        }
        _changes.tryEmit(ChannelPublisherSettingsChange(userId = cleanUserId, channelId = cleanChatId))
    }

    fun clearForUser(context: Context, userId: String) {
        val cleanUserId = userId.trim()
        if (cleanUserId.isEmpty()) return
        val prefix = userPrefix(cleanUserId)
        val prefs = userScopedPrefs(context, PREFS_NAME)
        val keysToRemove = prefs.all.keys.filter { it.startsWith(prefix) }
        if (keysToRemove.isNotEmpty()) {
            prefs.edit {
                keysToRemove.forEach(::remove)
            }
        }
        _changes.tryEmit(ChannelPublisherSettingsChange(userId = cleanUserId, channelId = null))
    }

    private fun userPrefix(userId: String): String = "u_${userId.length}_${userId}_"

    private fun chatKey(userId: String, chatId: String): String = "${userPrefix(userId)}c_$chatId"
}
