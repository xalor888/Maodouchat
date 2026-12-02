package com.maodouchat.domain.conversation

object MessageNotificationAvatarPolicy {

    fun resolve(
        isGroup: Boolean,
        groupAvatar: String?,
        senderAvatar: String?,
        hideDetails: Boolean,
    ): String? {
        if (hideDetails) return null
        return (if (isGroup) groupAvatar else senderAvatar)
            ?.trim()
            ?.takeIf(String::isNotBlank)
    }
}
