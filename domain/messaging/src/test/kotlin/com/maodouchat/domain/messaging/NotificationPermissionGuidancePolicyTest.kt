package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NotificationPermissionGuidancePolicyTest {

    @Test
    fun `banner is shown when in-app notifications are on but the OS blocks them`() {
        assertTrue(
            NotificationPermissionGuidancePolicy.shouldShowBanner(
                notificationsEnabled = true,
                systemPermissionGranted = false,
            )
        )
    }

    @Test
    fun `banner is hidden once the OS permission is granted`() {
        assertFalse(
            NotificationPermissionGuidancePolicy.shouldShowBanner(
                notificationsEnabled = true,
                systemPermissionGranted = true,
            )
        )
    }

    @Test
    fun `banner is hidden when the user turned notifications off in-app`() {
        assertFalse(
            NotificationPermissionGuidancePolicy.shouldShowBanner(
                notificationsEnabled = false,
                systemPermissionGranted = false,
            )
        )
    }
}
