package com.maodouchat.feature.matrix.domain

data class MatrixRoomNotification(
    val roomId: String,
    val title: String,
    val body: String,
    val lastEventId: String,
    val timestamp: Long,
    val muted: Boolean,
    val count: Int,
    val recentBodies: List<String>,
)

/**
 * Merges events from the same room into one notification while keeping a count
 * and a short expandable history. No global 30-item drop: rooms are tracked
 * independently and the UI decides how many lines to render.
 */
class MatrixNotificationAccumulator(
    private val maxRooms: Int = 100,
    private val maxLinesPerRoom: Int = 5,
) {
    private val rooms = LinkedHashMap<String, MatrixRoomNotification>()

    fun add(content: MatrixNotificationContent, timestamp: Long = System.currentTimeMillis()): MatrixRoomNotification {
        val old = rooms[content.roomId]
        val merged = MatrixRoomNotification(
            roomId = content.roomId,
            title = content.title,
            body = content.body,
            lastEventId = content.eventId,
            timestamp = timestamp,
            muted = content.muted,
            count = (old?.count ?: 0) + 1,
            recentBodies = ((old?.recentBodies ?: emptyList()) + content.body)
                .takeLast(maxLinesPerRoom),
        )
        rooms.remove(content.roomId)
        rooms[content.roomId] = merged
        while (rooms.size > maxRooms) {
            rooms.remove(rooms.keys.first())
        }
        return merged
    }

    fun remove(roomId: String): MatrixRoomNotification? = rooms.remove(roomId)

    fun get(roomId: String): MatrixRoomNotification? = rooms[roomId]

    fun snapshot(): List<MatrixRoomNotification> =
        rooms.values.sortedByDescending { it.timestamp }

    fun clear() {
        rooms.clear()
    }
}
