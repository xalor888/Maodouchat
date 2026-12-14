package com.maodouchat.feature.matrix

import com.maodouchat.feature.matrix.domain.MatrixNotificationTimelinePager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MatrixNotificationPagerTest {

    @Test
    fun `100 rooms are subscribed in pages of 30 without duplicates`() {
        val pager = MatrixNotificationTimelinePager(pageSize = 30, maxActive = 120)
        val rooms = (1..100).map { "!r$it:server" }

        val p1 = pager.update(rooms)
        assertEquals(30, p1.subscribe.size)
        assertEquals(30, p1.active.size)
        assertEquals("!r1:server", p1.subscribe.first())
        assertEquals("!r30:server", p1.subscribe.last())

        val p2 = pager.update(rooms)
        assertEquals(30, p2.subscribe.size)
        assertEquals("!r31:server", p2.subscribe.first())

        val p3 = pager.update(rooms)
        assertEquals(30, p3.subscribe.size)
        assertEquals(90, p3.active.size)

        val p4 = pager.update(rooms)
        assertEquals(10, p4.subscribe.size)
        assertEquals(100, p4.active.distinct().size)
        assertTrue(p4.active.distinct().size == p4.active.size)
    }

    @Test
    fun `active window evicts the oldest room and reports unsubscribe`() {
        val pager = MatrixNotificationTimelinePager(pageSize = 30, maxActive = 60)
        val rooms = (1..70).map { "!r$it:server" }
        pager.update(rooms)
        pager.update(rooms)
        val third = pager.update(rooms)
        assertEquals(10, third.subscribe.size)
        assertEquals(10, third.unsubscribe.size)
        assertEquals(60, third.active.size)
        assertTrue(third.active.none { it in third.unsubscribe })
    }

    @Test
    fun `removed room is unsubscribed`() {
        val pager = MatrixNotificationTimelinePager(pageSize = 30, maxActive = 60)
        val rooms = (1..3).map { "!r$it:server" }
        pager.update(rooms)
        val plan = pager.update(rooms - "!r2:server")
        assertEquals(listOf("!r2:server"), plan.unsubscribe)
        assertEquals(2, plan.active.size)
    }
}
