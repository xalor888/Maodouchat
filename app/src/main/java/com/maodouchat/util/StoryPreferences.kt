package com.maodouchat.util

import android.content.Context
import androidx.core.content.edit
import com.maodouchat.domain.conversation.StoryJsonPolicy
import com.maodouchat.domain.conversation.StoryStoreData

/**
 * 动态（Stories）按账号隔离的本地缓存，用于首屏秒开与离线回退；权威状态由服务端同步。
 */
object StoryPreferences {
    private const val PREFS_NAME = "story_prefs"
    private const val KEY_DATA = "stories"

    fun load(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
    ): StoryStoreData {
        val userId = currentUserId(context) ?: return StoryStoreData()
        val raw = userScopedPrefs(context, PREFS_NAME)
            .getString(userScopedKey(KEY_DATA, userId), null)
            ?: return StoryStoreData()
        return StoryJsonPolicy.decode(raw, nowMs = nowMs)
    }

    fun save(
        context: Context,
        data: StoryStoreData,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val userId = currentUserId(context) ?: return
        val key = userScopedKey(KEY_DATA, userId)
        val encoded = StoryJsonPolicy.encode(data, nowMs = nowMs)
        val normalized = StoryJsonPolicy.decode(encoded, nowMs = nowMs)
        userScopedPrefs(context, PREFS_NAME).edit {
            if (normalized.isEmpty) {
                remove(key)
            } else {
                putString(key, encoded)
            }
        }
    }

    fun clearForUser(context: Context, userId: String) {
        if (userId.isBlank()) return
        userScopedPrefs(context, PREFS_NAME).edit {
            remove(userScopedKey(KEY_DATA, userId))
        }
    }
}
