package com.maodouchat.domain.groups

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GroupMemberLimitPolicyTest {
    @Test
    fun `upper bound follows server global limit and hard cap`() {
        assertEquals(2, GroupMemberLimitPolicy.upperBound(1))
        assertEquals(200, GroupMemberLimitPolicy.upperBound(200))
        assertEquals(500, GroupMemberLimitPolicy.upperBound(10_000))
    }

    @Test
    fun `effective uses group override and falls back to global default`() {
        assertEquals(7, GroupMemberLimitPolicy.effective(7, 200))
        assertEquals(200, GroupMemberLimitPolicy.effective(null, 200))
    }

    @Test
    fun `range is inclusive at two and the global ceiling`() {
        assertFalse(GroupMemberLimitPolicy.isWithinRange(1, 50))
        assertTrue(GroupMemberLimitPolicy.isWithinRange(2, 50))
        assertTrue(GroupMemberLimitPolicy.isWithinRange(50, 50))
        assertFalse(GroupMemberLimitPolicy.isWithinRange(51, 50))
    }

    @Test
    fun `parse distinguishes empty non numeric and out of range`() {
        assertEquals(
            GroupMemberLimitPolicy.Parsed(null, GroupMemberLimitPolicy.Error.EMPTY),
            GroupMemberLimitPolicy.parse("  ", 50),
        )
        assertEquals(
            GroupMemberLimitPolicy.Parsed(null, GroupMemberLimitPolicy.Error.NOT_A_NUMBER),
            GroupMemberLimitPolicy.parse("abc", 50),
        )
        assertEquals(
            GroupMemberLimitPolicy.Parsed(null, GroupMemberLimitPolicy.Error.OUT_OF_RANGE),
            GroupMemberLimitPolicy.parse("51", 50),
        )
        assertEquals(GroupMemberLimitPolicy.Parsed(12, null), GroupMemberLimitPolicy.parse(" 12 ", 50))
        assertNull(GroupMemberLimitPolicy.parse("12", 50).error)
    }
}
