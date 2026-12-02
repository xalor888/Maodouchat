package com.maodouchat.domain.messaging

/**
 * 通知页的系统权限引导判定：
 * 应用内通知开着、但系统没有授予通知权限时，开关本身不会产生任何通知，
 * 必须引导用户去系统设置，而不是让页面继续显示「已开启」。
 */
object NotificationPermissionGuidancePolicy {

    fun shouldShowBanner(
        notificationsEnabled: Boolean,
        systemPermissionGranted: Boolean,
    ): Boolean = notificationsEnabled && !systemPermissionGranted
}
