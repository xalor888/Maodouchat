package com.maodouchat.feature.matrix

import com.maodouchat.feature.matrix.domain.MatrixNotificationAccumulator
import com.maodouchat.feature.matrix.domain.MatrixNotificationContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MatrixNotificationAccumulatorTest {

    @Test
    fun `same room events merge into one item with count`() {
        val accumulator = MatrixNotificationAccumulator()
        accumulator.add(content("!room:server", "a", "\$e1", "Alice: one"), 1_000)
        val merged = accumulator.add(content("!room:server", "a", "\$e2", "Alice: two"), 2_000)

        assertEquals(1, accumulator.snapshot().size)
        assertEquals(2, merged.count)
        assertEquals("\$e2", merged.lastEventId)
        assertEquals("Alice: two", merged.body)
        assertEquals(listOf("Alice: one", "Alice: two"), merged.recentBodies)
    }

    @Test
    fun `different rooms stay separate and sorted by latest`() {
        val accumulator = MatrixNotificationAccumulator()
        accumulator.add(content("!a:server", "A", "\$a1", "A1"), 1_000)
        accumulator.add(content("!b:server", "B", "\$b1", "B1"), 2_000)
        assertEquals(listOf("B", "A"), accumulator.snapshot().map { it.title })
    }

    @Test
    fun `recent lines are bounded per room`() {
        val accumulator = MatrixNotificationAccumulator(maxLinesPerRoom = 3)
        repeat(5) { index ->
            accumulator.add(content("!room:server", "room", "\$e$index", "line $index"), index.toLong())
        }
        assertEquals(listOf("line 2", "line 3", "line 4"), accumulator.snapshot().single().recentBodies)
        assertEquals(5, accumulator.snapshot().single().count)
    }

    @Test
    fun `remove returns the room state`() {
        val accumulator = MatrixNotificationAccumulator()
        accumulator.add(content("!room:server", "room", "\$e1", "one"), 1_000)
        assertEquals(1, accumulator.remove("!room:server")?.count)
        assertNull(accumulator.get("!room:server"))
    }

    private fun content(
        roomId: String,
        title: String,
        eventId: String,
        body: String,
    ) = MatrixNotificationContent(
        title = title,
        body = body,
        roomId = roomId,
        eventId = eventId,
        muted = false,
    )
}
