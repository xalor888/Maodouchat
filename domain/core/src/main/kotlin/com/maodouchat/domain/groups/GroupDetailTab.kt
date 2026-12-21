package com.maodouchat.domain.groups

import com.maodouchat.core.model.MediaCenterCategory

enum class GroupDetailTab(val mediaCategory: MediaCenterCategory? = null) {
    MEMBERS,
    AUDIT,
    MEDIA(MediaCenterCategory.MEDIA),
    FILES(MediaCenterCategory.FILES),
    VOICE(MediaCenterCategory.VOICE),
    LOCATION(MediaCenterCategory.LOCATION),
    LINKS(MediaCenterCategory.LINKS),
}

/**
 * 群详情页签的可见集合。
 *
 * 审计日志在服务端只允许群主/管理员读取（`GET /api/chats/{id}/audit`），
 * 普通成员不应看到入口，否则点进去只会拿到 403。
 */
fun visibleGroupDetailTabs(canManageGroup: Boolean): List<GroupDetailTab> =
    if (canManageGroup) GroupDetailTab.entries else GroupDetailTab.entries.filterNot { it == GroupDetailTab.AUDIT }
