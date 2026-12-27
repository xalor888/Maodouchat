package com.maodouchat.util

import android.content.Context
import androidx.core.content.edit
import com.maodouchat.domain.conversation.StoryJsonPolicy
import com.maodouchat.domain.conversation.StoryStoreData

/**
 * 动态（Stories）本地缓存：按账号隔离，仅保存在本机，不向服务器上传明文动态。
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
