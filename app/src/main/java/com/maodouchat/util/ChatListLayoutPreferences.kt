package com.maodouchat.util

import android.content.Context
import androidx.core.content.edit
import com.maodouchat.domain.conversation.ChatListLayoutMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 会话列表行布局模式（两行 / 三行）：按账号隔离的本地偏好。
 *
 * [layoutMode] 为 null 表示尚未从磁盘读取；会话列表据此触发一次读取，
 * 设置页写入后同进程立即生效。
 */
object ChatListLayoutPreferences {
    private const val PREFS_NAME = "chat_list_layout_prefs"
    private const val KEY_LAYOUT_MODE = "layout_mode"

    private val _layoutMode = MutableStateFlow<ChatListLayoutMode?>(null)
    val layoutMode: StateFlow<ChatListLayoutMode?> = _layoutMode.asStateFlow()

    fun getLayoutMode(context: Context): ChatListLayoutMode {
        val userId = currentUserId(context) ?: return ChatListLayoutMode.DEFAULT
        val raw = userScopedPrefs(context, PREFS_NAME)
            .getString(userScopedKey(KEY_LAYOUT_MODE, userId), null)
        val mode = ChatListLayoutMode.fromId(raw)
        _layoutMode.value = mode
        return mode
    }

    fun setLayoutMode(context: Context, mode: ChatListLayoutMode) {
        val userId = currentUserId(context) ?: return
        userScopedPrefs(context, PREFS_NAME)
            .edit { putString(userScopedKey(KEY_LAYOUT_MODE, userId), mode.id) }
        _layoutMode.value = mode
    }
}
