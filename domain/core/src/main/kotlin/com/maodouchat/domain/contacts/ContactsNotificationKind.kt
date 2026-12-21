package com.maodouchat.domain.contacts

/** 通讯录实时事件写入通知中心时的语义类型；标题由 app 层按当前语言取资源。 */
enum class ContactsNotificationKind {
    FRIEND_REQUEST,
    GROUP_INVITE
}
