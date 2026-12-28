package com.maodouchat.ui.navigation

import androidx.navigation.NavHostController
import com.maodouchat.navigation.Routes

/**
 * 同路由不同 chatId 必须替换旧 NavBackStackEntry。
 *
 * `launchSingleTop = true` 会复用栈顶 entry 的 SavedStateHandle；
 * ChatDetailViewModel 只在 init 读一次 chatId，于是点会话 B 仍显示 A 的消息，
 * 单聊转密聊时也会复用普通会话 VM。`popUpTo(inclusive = true)` 保证新 entry /
 * 新 SavedStateHandle / 新 ViewModelStore 作用域。
 */
internal fun NavHostController.navigateToTwoPaneChat(
    chatId: String,
    messageId: String? = null,
    topicId: String? = null,
) {
    navigate(Routes.chatDetailTwoPane(chatId, messageId, topicId)) {
        popUpTo(Routes.CHAT_DETAIL_TWO_PANE) { inclusive = true }
    }
}

internal fun NavHostController.navigateToChatDetailReplacing(
    chatId: String,
    messageId: String? = null,
    topicId: String? = null,
) {
    navigate(Routes.chatDetail(chatId, messageId, topicId)) {
        popUpTo(Routes.CHAT_DETAIL) { inclusive = true }
    }
}
