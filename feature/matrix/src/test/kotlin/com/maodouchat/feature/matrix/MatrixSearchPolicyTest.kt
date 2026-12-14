package com.maodouchat.feature.matrix

import com.maodouchat.feature.matrix.domain.MatrixMessage
import com.maodouchat.feature.matrix.domain.MatrixRoomSummary
import com.maodouchat.feature.matrix.domain.MatrixSearchPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MatrixSearchPolicyTest {

    @Test
    fun `room search matches name canonical and alternative aliases case insensitively`() {
        val rooms = listOf(
            room("!a", "Design Team", "#design:matrix.org", listOf("#ui:matrix.org")),
            room("!b", "Backend", "#backend:matrix.org"),
            room("!c", "Random", null),
        )

        assertEquals(listOf("!a"), MatrixSearchPolicy.filterRooms(rooms, "design").map { it.roomId })
        assertEquals(listOf("!a"), MatrixSearchPolicy.filterRooms(rooms, "#DESIGN").map { it.roomId })
        assertEquals(listOf("!a"), MatrixSearchPolicy.filterRooms(rooms, "ui:matrix").map { it.roomId })
        assertEquals(listOf("!b"), MatrixSearchPolicy.filterRooms(rooms, "backend").map { it.roomId })
        assertEquals(rooms, MatrixSearchPolicy.filterRooms(rooms, "   "))
    }

    @Test
    fun `alias match is distinguishable from a name match`() {
        val target = room("!a", "Design Team", "#design:matrix.org", listOf("#ui:matrix.org"))
        assertTrue(MatrixSearchPolicy.matchesAlias(target, "ui:matrix"))
        assertTrue(!MatrixSearchPolicy.matchesAlias(target, "Team"))
    }

    @Test
    fun `message search returns chronological hits with local indexes`() {
        val messages = listOf(
            message("\$a", "hello world"),
            message("\$b", "unrelated"),
            message("\$c", "World domination meeting"),
        )

        val hits = MatrixSearchPolicy.searchMessages(messages, "world")

        assertEquals(listOf("\$a", "\$c"), hits.map { it.eventId })
        assertEquals(listOf(0, 2), hits.map { it.messageIndex })
        assertTrue(hits.first().snippet.contains("hello world"))
    }

    @Test
    fun `empty query and no matches are explicit empty results`() {
        val messages = listOf(message("\$a", "hello"))
        assertTrue(MatrixSearchPolicy.searchMessages(messages, " ").isEmpty())
        assertTrue(MatrixSearchPolicy.searchMessages(messages, "missing").isEmpty())
    }

    @Test
    fun `long message snippet is trimmed around the match`() {
        val body = "x".repeat(100) + " needle " + "y".repeat(100)
        val snippet = MatrixSearchPolicy.snippet(body, "needle")
        assertTrue(snippet.startsWith("…"))
        assertTrue(snippet.endsWith("…"))
        assertTrue(snippet.contains("needle"))
        assertTrue(snippet.length < body.length)
    }

    @Test
    fun `result limit is bounded`() {
        val messages = (1..10).map { message("$it", "match $it") }
        assertEquals(3, MatrixSearchPolicy.searchMessages(messages, "match", maxResults = 3).size)
    }

    private fun room(
        id: String,
        name: String,
        alias: String?,
        alternatives: List<String> = emptyList(),
    ) = MatrixRoomSummary(
        roomId = id,
        name = name,
        canonicalAlias = alias,
        alternativeAliases = alternatives,
    )

    private fun message(id: String, body: String) = MatrixMessage(
        eventId = id,
        roomId = "!room",
        senderId = "@alice:matrix.org",
        senderName = "Alice",
        body = body,
        timestamp = 1_700_000_000_000,
        isOwn = false,
    )
}
