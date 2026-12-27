package com.maodouchat.util

import android.content.Context
import androidx.core.content.edit
import com.maodouchat.domain.groups.ChannelSettingsPolicy

/**
 * 频道公开 `@username` 本地缓存（按账号与 `chatId` 隔离）。
 *
 * 服务端当前未在 `ChatDto` 中下发 `channelUsername`，这里仅保存最近一次经服务端确认的值，
 * 供设置页回显、复制/分享链接与清除；每次保存成功都会以服务端返回值覆盖。
 */
object ChannelUsernamePreferences {
    private const val PREFS_NAME = "channel_username_prefs"

    private fun key(userId: String, chatId: String): String =
        userScopedKey("ch_${chatId.length}_$chatId", userId)

    fun getUsername(context: Context, chatId: String): String? {
        if (chatId.isBlank()) return null
        val userId = currentUserId(context) ?: return null
        val raw = userScopedPrefs(context, PREFS_NAME).getString(key(userId, chatId), null)
            ?: return null
        return ChannelSettingsPolicy.normalizeUsernameDraft(raw).takeIf { it.isNotEmpty() }
    }

    fun setUsername(context: Context, chatId: String, username: String?) {
        if (chatId.isBlank()) return
        val userId = currentUserId(context) ?: return
        val normalized = username?.let(ChannelSettingsPolicy::normalizeUsernameDraft)?.takeIf { it.isNotEmpty() }
        userScopedPrefs(context, PREFS_NAME).edit {
            val prefKey = key(userId, chatId)
            if (normalized == null) remove(prefKey) else putString(prefKey, normalized)
        }
    }
}
