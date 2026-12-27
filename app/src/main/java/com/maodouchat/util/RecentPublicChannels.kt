package com.maodouchat.util

import android.content.Context
import androidx.core.content.edit
import com.maodouchat.domain.groups.ChannelDiscoveryPolicy
import org.json.JSONArray

/** Account-isolated history of recently opened public channel handles. */
object RecentPublicChannels {
    private const val PREFS_NAME = "recent_public_channels_prefs"

    private fun key(userId: String): String = userScopedKey("handles", userId)

    fun load(context: Context): List<String> {
        val userId = currentUserId(context) ?: return emptyList()
        val raw = userScopedPrefs(context, PREFS_NAME).getString(key(userId), null) ?: return emptyList()
        val items = runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    add(array.getString(index))
                }
            }
        }.getOrDefault(emptyList())
        return ChannelDiscoveryPolicy.normalizeRecentList(items)
    }

    fun push(context: Context, username: String): List<String> {
        val userId = currentUserId(context) ?: return emptyList()
        val updated = ChannelDiscoveryPolicy.pushRecentChannel(load(context), username)
        persist(context, userId, updated)
        return updated
    }

    fun clear(context: Context) {
        val userId = currentUserId(context) ?: return
        userScopedPrefs(context, PREFS_NAME).edit { remove(key(userId)) }
    }

    private fun persist(context: Context, userId: String, handles: List<String>) {
        val array = JSONArray()
        handles.forEach(array::put)
        userScopedPrefs(context, PREFS_NAME).edit {
            putString(key(userId), array.toString())
        }
    }
}
