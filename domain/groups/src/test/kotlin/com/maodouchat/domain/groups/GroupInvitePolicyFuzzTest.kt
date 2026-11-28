package com.maodouchat.domain.groups

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// ---------- oracle ----------

// 两张选项表逐字抄自 GroupInvitePolicy.kt。
private val EXPIRY_OPTIONS_ORACLE219 = listOf(86_400L, 259_200L, 604_800L, 2_592_000L)
private val MAX_USES_OPTIONS_ORACLE219 = listOf(1, 5, 10, 50, 100, 200, 500, 1000)

private const val DEFAULT_EXPIRY_ORACLE219 = 604_800L
private const val DEFAULT_MAX_USES_ORACLE219 = 100

// ---------- generators ----------

private val EXPIRY_EDGE219 = listOf(
    -1L, 0L, 1L, 86_399L, 86_400L, 86_401L, 259_199L, 259_200L, 259_201L,
    604_799L, 604_800L, 604_801L, 2_591_999L, 2_592_000L, 2_592_001L,
    Long.MAX_VALUE, Long.MIN_VALUE,
)

private val USES_EDGE219 = listOf(
    -1, 0, 1, 2, 4, 5, 6, 9, 10, 11, 49, 50, 51, 99, 100, 101, 199, 200, 201,
    499, 500, 501, 999, 1000, 1001, Int.MAX_VALUE, Int.MIN_VALUE,
)

private fun randomExpiry219(r: Random): Long = when (r.nextInt(5)) {
    0 -> EXPIRY_EDGE219[r.nextInt(EXPIRY_EDGE219.size)]
    1 -> EXPIRY_OPTIONS_ORACLE219[r.nextInt(EXPIRY_OPTIONS_ORACLE219.size)] +
        r.nextLong(-2L, 3L)
    2 -> r.nextLong(0L, 31L * 86_400L) * 86_400L
    3 -> r.nextLong(0L, 2_592_001L)
    else -> r.nextLong()
}

private fun randomUses219(r: Random): Int = when (r.nextInt(5)) {
    0 -> USES_EDGE219[r.nextInt(USES_EDGE219.size)]
    1 -> MAX_USES_OPTIONS_ORACLE219[r.nextInt(MAX_USES_OPTIONS_ORACLE219.size)] +
        r.nextInt(-2, 3)
    2 -> r.nextInt(0, 2001)
    3 -> r.nextInt(0, 1001)
    else -> r.nextInt()
}

// ---------- tests ----------

class GroupInvitePolicyFuzzTest {

    @Test
    fun randomCases() {
        val r = Random(219301)
        repeat(300) {
            val expiry = randomExpiry219(r)
            assertEquals(expiry in EXPIRY_OPTIONS_ORACLE219, expiry in GroupInvitePolicy.EXPIRY_OPTIONS)
            val uses = randomUses219(r)
            assertEquals(uses in MAX_USES_OPTIONS_ORACLE219, uses in GroupInvitePolicy.MAX_USES_OPTIONS)
        }
    }

    @Test
    fun boundaryCases() {
        val r = Random(219302)
        repeat(200) {
            val expiry = EXPIRY_EDGE219[r.nextInt(EXPIRY_EDGE219.size)]
            assertEquals(expiry in EXPIRY_OPTIONS_ORACLE219, expiry in GroupInvitePolicy.EXPIRY_OPTIONS)
            val uses = USES_EDGE219[r.nextInt(USES_EDGE219.size)]
            assertEquals(uses in MAX_USES_OPTIONS_ORACLE219, uses in GroupInvitePolicy.MAX_USES_OPTIONS)
        }
        // 档位 ±1 都不在表里：选项是孤立点。
        for (d in EXPIRY_OPTIONS_ORACLE219) {
            assertFalse(d - 1 in GroupInvitePolicy.EXPIRY_OPTIONS)
            assertTrue(d in GroupInvitePolicy.EXPIRY_OPTIONS)
            assertFalse(d + 1 in GroupInvitePolicy.EXPIRY_OPTIONS)
        }
        for (u in MAX_USES_OPTIONS_ORACLE219) {
            assertFalse(u - 1 in GroupInvitePolicy.MAX_USES_OPTIONS)
            assertTrue(u in GroupInvitePolicy.MAX_USES_OPTIONS)
            assertFalse(u + 1 in GroupInvitePolicy.MAX_USES_OPTIONS)
        }
    }

    @Test
    fun pinnedCases() {
        assertEquals(EXPIRY_OPTIONS_ORACLE219, GroupInvitePolicy.EXPIRY_OPTIONS)
        assertEquals(MAX_USES_OPTIONS_ORACLE219, GroupInvitePolicy.MAX_USES_OPTIONS)
        assertEquals(DEFAULT_EXPIRY_ORACLE219, GroupInvitePolicy.DEFAULT_EXPIRY_SECONDS)
        assertEquals(DEFAULT_MAX_USES_ORACLE219, GroupInvitePolicy.DEFAULT_MAX_USES)
        assertEquals(7L * 24L * 60L * 60L, GroupInvitePolicy.DEFAULT_EXPIRY_SECONDS)
        // 默认值落在选项表里：有效期是第 3 档（7 天），次数是第 5 档（100 次）。
        assertEquals(GroupInvitePolicy.DEFAULT_EXPIRY_SECONDS, GroupInvitePolicy.EXPIRY_OPTIONS[2])
        assertEquals(GroupInvitePolicy.DEFAULT_MAX_USES, GroupInvitePolicy.MAX_USES_OPTIONS[4])
    }

    @Test
    fun invariantsCases() {
        val expiry = GroupInvitePolicy.EXPIRY_OPTIONS
        val uses = GroupInvitePolicy.MAX_USES_OPTIONS
        // 两张表都严格递增。
        for (i in 1 until expiry.size) assertTrue(expiry[i] > expiry[i - 1])
        for (i in 1 until uses.size) assertTrue(uses[i] > uses[i - 1])
        // 有效期档位是 1/3/7/30 天：全是 86400 的整倍数，落在 [1 天, 30 天] 内。
        for (d in expiry) {
            assertEquals(0L, d % 86_400L)
            assertTrue(d in 86_400L..2_592_000L)
        }
        assertEquals(listOf(1L, 3L, 7L, 30L), expiry.map { it / 86_400L })
        // 次数档位全在 [1, 1000] 内。
        for (u in uses) assertTrue(u in 1..1000)
        assertEquals(4, expiry.size)
        assertEquals(8, uses.size)
    }
}
