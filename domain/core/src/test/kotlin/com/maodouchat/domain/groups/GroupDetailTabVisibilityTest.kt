package com.maodouchat.domain.groups

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GroupDetailTabVisibilityTest {

    @Test
    fun `members do not see the audit tab`() {
        val tabs = visibleGroupDetailTabs(canManageGroup = false)
        assertFalse(GroupDetailTab.AUDIT in tabs)
        assertTrue(GroupDetailTab.MEMBERS in tabs)
        assertTrue(GroupDetailTab.MEDIA in tabs)
    }

    @Test
    fun `owner and admin see every tab`() {
        val tabs = visibleGroupDetailTabs(canManageGroup = true)
        assertTrue(GroupDetailTab.entries.all { it in tabs })
    }
}
