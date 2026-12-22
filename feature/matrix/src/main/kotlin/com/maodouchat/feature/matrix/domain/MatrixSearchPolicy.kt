package com.maodouchat.feature.matrix.domain

import java.text.Normalizer
import java.util.Locale

/**
 * One message search hit. Sender/timestamp are copied in so the results panel
 * can render a row even when the event is not (yet) in the loaded timeline.
 */
data class MatrixMessageSearchHit(
    val eventId: String,
    val snippet: String,
    val senderName: String? = null,
    val senderId: String? = null,
    val timestamp: Long? = null,
)

/**
 * Pure matching rules used by the Matrix slice.
 *
 * Room search matches the display name, canonical alias, alternative aliases
 * and the room topic. [searchMessages] matches one already-available message
 * list and performs no I/O; [MatrixHistorySearchPolicy] is what pages older
 * history in and re-uses this matcher on every page. Messages whose body is a
 * local placeholder (a failed decryption or an unsupported encrypted event) are
 * not searchable text, so they are skipped instead of matching the placeholder
 * wording.
 *
 * Both sides are compared on an NFKC-normalized, lower-cased copy, so
 * full-width Latin (`ＷＯＲＬＤ`) and composed accents still match their plain
 * forms. Hits are returned newest first.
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
            val seenEventIds = LinkedHashSet<String>()
            messages.sortedByDescending { it.timestamp }.forEach { message ->
                if (size >= safeMax) return@buildList
                if (!hasSearchableText(message)) return@forEach
                if (matchesText(message.body, needle) && seenEventIds.add(message.eventId)) {
                    add(
                        MatrixMessageSearchHit(
                            eventId = message.eventId,
                            snippet = snippet(message.body, query),
                            senderName = message.senderName,
                            senderId = message.senderId,
                            timestamp = message.timestamp,
                        ),
                    )
                }
            }
        }
    }

    /**
     * A message is searchable only when its body is real conversation text.
     * Encrypted events that could not be decrypted carry the local placeholder
     * string, which would otherwise answer every query that happens to contain
     * those words.
     */
    fun hasSearchableText(message: MatrixMessage): Boolean =
        !message.decryptionFailed && message.kind != MatrixMessageKind.ENCRYPTED

    /** Case- and width-insensitive containment; [normalizedNeedle] comes from [normalize]. */
    fun matchesText(body: String, normalizedNeedle: String): Boolean =
        normalizedNeedle.isNotEmpty() && normalize(body).contains(normalizedNeedle)

    fun snippet(body: String, rawQuery: String): String {
        val needle = normalize(rawQuery)
        if (needle.isEmpty()) return body
        // Prefer a direct index so the snippet is cut at the real match. When
        // NFKC rewrote the text (full-width/composed forms) fall back to the
        // normalized index clamped into the original body.
        val direct = body.indexOf(rawQuery.trim(), ignoreCase = true)
        val index = if (direct >= 0) {
            direct
        } else {
            val found = normalize(body).indexOf(needle)
            if (found < 0) return body
            found.coerceAtMost((body.length - 1).coerceAtLeast(0))
        }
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
        if (normalize(room.name).contains(needle)) return true
        if (normalize(room.roomId).contains(needle)) return true
        room.topic?.takeIf { it.isNotBlank() }
            ?.let { if (normalize(it).contains(needle)) return true }
        return aliases(room).any { it.contains(needle) }
    }

    private fun aliases(room: MatrixRoomSummary): List<String> = buildList {
        room.canonicalAlias?.takeIf { it.isNotBlank() }?.let(::add)
        room.alternativeAliases.filterTo(this) { it.isNotBlank() }
    }.map(::normalize)

    /** NFKC folds full-width Latin and composed accents before case folding. */
    fun normalize(value: String): String =
        Normalizer.normalize(value.trim(), Normalizer.Form.NFKC).lowercase(Locale.ROOT)
}
