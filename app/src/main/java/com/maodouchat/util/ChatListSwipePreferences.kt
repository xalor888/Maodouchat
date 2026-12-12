package com.maodouchat.util

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 会话左滑动作，对应 TG `ui/Components/SwipeGestureSettingsView.java:28` 的 6 个选项。
 *
 * TG 每个值都是「单动作」；MD 额外保留 [DEFAULT]，即现有的「静音 + 归档 + 删除」三动作条，
 * 避免已有用户升级后高频操作从滑动消失（表 2「双向滑动」仍成立）。
 */
enum class ChatListLeftSwipeAction(val id: String) {
    DEFAULT("default"),
    PIN("pin"),
    READ("read"),
    ARCHIVE("archive"),
    MUTE("mute"),
    DELETE("delete"),
    FOLDER("folder");

    /** 是否为 TG 语义的单动作模式（左滑只露一个 76dp 动作块）。 */
    val isSingleAction: Boolean get() = this != DEFAULT

    companion object {
        /** 6 个 TG 动作，设置页只展示这些（不含 MD 默认三项）。 */
        val telegramOptions: List<ChatListLeftSwipeAction> =
            listOf(PIN, READ, ARCHIVE, MUTE, DELETE, FOLDER)

        fun fromId(raw: String?): ChatListLeftSwipeAction =
            entries.firstOrNull { it.id == raw } ?: DEFAULT
    }
}

/**
 * 会话列表左滑动作：按账号隔离的本地偏好。
 *
 * [leftSwipeAction] 为 null 表示尚未从磁盘读取；会话列表用 null 触发一次读取，
 * 设置页写入后同进程立即生效（无需重进会话列表）。
 */
object ChatListSwipePreferences {
    private const val PREFS_NAME = "chat_list_swipe_prefs"
    private const val KEY_LEFT_ACTION = "left_action"

    private val _leftSwipeAction = MutableStateFlow<ChatListLeftSwipeAction?>(null)
    val leftSwipeAction: StateFlow<ChatListLeftSwipeAction?> = _leftSwipeAction.asStateFlow()

    fun getLeftSwipeAction(context: Context): ChatListLeftSwipeAction {
        val userId = currentUserId(context) ?: return ChatListLeftSwipeAction.DEFAULT
        val raw = userScopedPrefs(context, PREFS_NAME)
            .getString(userScopedKey(KEY_LEFT_ACTION, userId), null)
        val action = ChatListLeftSwipeAction.fromId(raw)
        _leftSwipeAction.value = action
        return action
    }

    fun setLeftSwipeAction(context: Context, action: ChatListLeftSwipeAction) {
        val userId = currentUserId(context) ?: return
        userScopedPrefs(context, PREFS_NAME)
            .edit { putString(userScopedKey(KEY_LEFT_ACTION, userId), action.id) }
        _leftSwipeAction.value = action
    }
}
