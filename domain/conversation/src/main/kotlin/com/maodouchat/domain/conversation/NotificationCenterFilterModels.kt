package com.maodouchat.domain.conversation

import com.maodouchat.core.model.NotificationCenterItem

enum class NotifFilter {
    ALL,
    UNREAD,
    MESSAGE,
    MISSED_CALL,
    AI_TASK,
    POST_INTERACTION,
    FRIEND_REQUEST;

    fun matches(item: NotificationCenterItem): Boolean = when (this) {
        ALL -> true
        UNREAD -> !item.read
        MESSAGE -> item.type == NotificationCenterType.MESSAGE
        MISSED_CALL -> item.type == NotificationCenterType.MISSED_CALL
        AI_TASK -> item.type == NotificationCenterType.AI_TASK
        POST_INTERACTION -> item.type == NotificationCenterType.POST_INTERACTION
        // 好友与群邀请共用 Friends 分类，避免群邀请只出现在 All。
        FRIEND_REQUEST -> item.type == NotificationCenterType.FRIEND_REQUEST ||
            item.type == NotificationCenterType.GROUP_INVITE
    }
}
