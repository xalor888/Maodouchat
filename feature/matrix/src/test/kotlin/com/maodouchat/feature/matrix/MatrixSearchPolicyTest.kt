package com.maodouchat.feature.matrix

import com.maodouchat.feature.matrix.domain.MatrixMessage
import com.maodouchat.feature.matrix.domain.MatrixMessageKind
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
    fun `message search returns newest first hits`() {
        val messages = listOf(
            message("\$a", "hello world", timestamp = 1_700_000_000_000),
            message("\$b", "unrelated"),
            message("\$c", "World domination meeting", timestamp = 1_700_000_002_000),
        )

        val hits = MatrixSearchPolicy.searchMessages(messages, "world")

        assertEquals(listOf("\$c", "\$a"), hits.map { it.eventId })
        assertTrue(hits.first { it.eventId == "\$a" }.snippet.contains("hello world"))
    }

    @Test
    fun `matching folds full width latin and composed accents`() {
        val messages = listOf(
            message("\$wide", "ＷＯＲＬＤ domination"),
            message("\$accent", "caf\u00e9 meeting"),
            message("\$plain", "plain text"),
        )

        assertEquals(listOf("\$wide"), MatrixSearchPolicy.searchMessages(messages, "world").map { it.eventId })
        assertEquals(listOf("\$accent"), MatrixSearchPolicy.searchMessages(messages, "CAFE\u0301").map { it.eventId })
        assertTrue(MatrixSearchPolicy.searchMessages(messages, "ＷＯＲＬＤ").single().snippet.isNotEmpty())
    }

    @Test
    fun `regex metacharacters are treated as literal text`() {
        val messages = listOf(
            message("\$regex", "price is 10.5 (approx) [draft]"),
            message("\$other", "unrelated"),
        )

        assertEquals(
            listOf("\$regex"),
            MatrixSearchPolicy.searchMessages(messages, "10.5 (approx) [draft]").map { it.eventId },
        )
        assertEquals(listOf("\$regex"), MatrixSearchPolicy.searchMessages(messages, "(").map { it.eventId })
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

    @Test
    fun `room search also matches the room topic`() {
        val rooms = listOf(
            room("!a", "Design Team", "#design:matrix.org", topic = "Q4 组件库迁移"),
            room("!b", "Backend", "#backend:matrix.org", topic = "数据库扩容"),
        )

        assertEquals(listOf("!a"), MatrixSearchPolicy.filterRooms(rooms, "组件库").map { it.roomId })
        assertEquals(listOf("!b"), MatrixSearchPolicy.filterRooms(rooms, "扩容").map { it.roomId })
    }

    @Test
    fun `undecryptable encrypted messages are not searchable text`() {
        val messages = listOf(
            message("\$a", "hello world"),
            message(
                "\$b",
                "无法解密的消息",
                kind = MatrixMessageKind.ENCRYPTED,
                decryptionFailed = true,
            ),
        )

        // 占位文案不是可搜索文本：搜「无法解密」既不命中占位消息，也不命中普通消息。
        assertTrue(MatrixSearchPolicy.searchMessages(messages, "无法解密").isEmpty())
        assertTrue(MatrixSearchPolicy.searchMessages(messages, "消息").isEmpty())
        assertEquals(listOf("\$a"), MatrixSearchPolicy.searchMessages(messages, "world").map { it.eventId })
        assertTrue(MatrixSearchPolicy.hasSearchableText(messages.first()))
        assertTrue(!MatrixSearchPolicy.hasSearchableText(messages.last()))
    }

    @Test
    fun `duplicate event ids only produce one hit`() {
        val messages = listOf(
            message("\$dup", "find me"),
            message("\$dup", "find me again"),
        )

        val hits = MatrixSearchPolicy.searchMessages(messages, "find")

        assertEquals(1, hits.size)
        assertEquals("\$dup", hits.single().eventId)
    }

    private fun room(
        id: String,
        name: String,
        alias: String?,
        alternatives: List<String> = emptyList(),
        topic: String? = null,
    ) = MatrixRoomSummary(
        roomId = id,
        name = name,
        canonicalAlias = alias,
        alternativeAliases = alternatives,
        topic = topic,
    )

    private fun message(
        id: String,
        body: String,
        kind: MatrixMessageKind = MatrixMessageKind.TEXT,
        decryptionFailed: Boolean = false,
        timestamp: Long = 1_700_000_000_000,
    ) = MatrixMessage(
        eventId = id,
        roomId = "!room",
        senderId = "@alice:matrix.org",
        senderName = "Alice",
        body = body,
        timestamp = timestamp,
        isOwn = false,
        kind = kind,
        decryptionFailed = decryptionFailed,
    )
}
