package com.maodouchat.util

import android.content.Context
import androidx.core.content.edit
import com.maodouchat.domain.groups.ChannelPublisherJsonPolicy
import com.maodouchat.domain.groups.ChannelPublisherSettings

/**
 * Per-account, per-channel local preferences for post author signature display.
 *
 * Stored strictly on device without uploading plaintext channel metadata.
 */
object ChannelPublisherPreferences {
    private const val PREFS_NAME = "channel_publisher_prefs"

    fun getSettings(context: Context, chatId: String): ChannelPublisherSettings {
        val cleanChatId = chatId.trim()
        if (cleanChatId.isEmpty()) return ChannelPublisherSettings()
        val userId = currentUserId(context) ?: return ChannelPublisherSettings()
        val raw = userScopedPrefs(context, PREFS_NAME)
            .getString(chatKey(userId, cleanChatId), null)
            ?: return ChannelPublisherSettings()
        return ChannelPublisherJsonPolicy.decodeSettings(raw)
    }

    fun setSettings(context: Context, chatId: String, settings: ChannelPublisherSettings) {
        val cleanChatId = chatId.trim()
        if (cleanChatId.isEmpty()) return
        val userId = currentUserId(context) ?: return
        val key = chatKey(userId, cleanChatId)
        userScopedPrefs(context, PREFS_NAME).edit {
            if (settings.isDefault) {
                remove(key)
            } else {
                putString(key, ChannelPublisherJsonPolicy.encodeSettings(settings))
            }
        }
    }

    fun clearForUser(context: Context, userId: String) {
        if (userId.isBlank()) return
        val prefix = userPrefix(userId)
        val prefs = userScopedPrefs(context, PREFS_NAME)
        val keysToRemove = prefs.all.keys.filter { it.startsWith(prefix) }
        if (keysToRemove.isEmpty()) return
        prefs.edit {
            keysToRemove.forEach(::remove)
        }
    }

    private fun userPrefix(userId: String): String = "u_${userId.length}_${userId}_"

    private fun chatKey(userId: String, chatId: String): String = "${userPrefix(userId)}c_$chatId"
}
