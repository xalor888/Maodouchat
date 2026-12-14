package com.maodouchat.feature.matrix.domain

import java.util.Locale

data class MatrixMessageSearchHit(
    val eventId: String,
    val messageIndex: Int,
    val snippet: String,
)

/**
 * Pure local search used by the Matrix slice.
 *
 * Room search matches the display name, canonical alias and alternative
 * aliases. Message search only looks at the locally decrypted timeline that
 * the room screen already holds; it never performs a network request.
 */
object MatrixSearchPolicy {
    const val MAX_MESSAGE_RESULTS = 200
    private const val SNIPPET_RADIUS = 42

    fun filterRooms(rooms: List<MatrixRoomSummary>, query: String): List<MatrixRoomSummary> {
        val needle = normalize(query)
        if (needle.isEmpty()) return rooms
        return rooms.filter { matchesNormalized(it, needle) }
    }

    fun matchesRoom(room: MatrixRoomSummary, rawQuery: String): Boolean =
        matchesNormalized(room, normalize(rawQuery))

    fun matchesAlias(room: MatrixRoomSummary, rawQuery: String): Boolean {
        val needle = normalize(rawQuery)
        if (needle.isEmpty()) return false
        return aliases(room).any { it.contains(needle) }
    }

    fun searchMessages(
        messages: List<MatrixMessage>,
        query: String,
        maxResults: Int = MAX_MESSAGE_RESULTS,
    ): List<MatrixMessageSearchHit> {
        val needle = normalize(query)
        if (needle.isEmpty()) return emptyList()
        val safeMax = maxResults.coerceAtLeast(1)
        return buildList {
            messages.forEachIndexed { index, message ->
                if (size >= safeMax) return@buildList
                if (message.body.contains(needle, ignoreCase = true)) {
                    add(
                        MatrixMessageSearchHit(
                            eventId = message.eventId,
                            messageIndex = index,
                            snippet = snippet(message.body, needle),
                        ),
                    )
                }
            }
        }
    }

    fun snippet(body: String, rawQuery: String): String {
        val needle = normalize(rawQuery)
        if (needle.isEmpty()) return body
        val index = body.indexOf(needle, ignoreCase = true)
        if (index < 0) return body
        val start = (index - SNIPPET_RADIUS).coerceAtLeast(0)
        val end = (index + needle.length + SNIPPET_RADIUS).coerceAtMost(body.length)
        return buildString {
            if (start > 0) append('…')
            append(body.substring(start, end).replace('\n', ' '))
            if (end < body.length) append('…')
        }
    }

    private fun matchesNormalized(room: MatrixRoomSummary, needle: String): Boolean {
        if (needle.isEmpty()) return true
        if (room.name.contains(needle, ignoreCase = true)) return true
        if (room.roomId.contains(needle, ignoreCase = true)) return true
        return aliases(room).any { it.contains(needle) }
    }

    private fun aliases(room: MatrixRoomSummary): List<String> = buildList {
        room.canonicalAlias?.takeIf { it.isNotBlank() }?.let(::add)
        room.alternativeAliases.filterTo(this) { it.isNotBlank() }
    }.map(::normalize)

    private fun normalize(value: String): String = value.trim().lowercase(Locale.ROOT)
}
