package com.maodouchat.feature.matrix.domain

data class MatrixIncomingMessage(
    val eventId: String,
    val roomId: String,
    val roomName: String,
    val senderId: String,
    val senderName: String?,
    val body: String,
    val kind: MatrixMessageKind,
    val timestamp: Long,
    val isOwn: Boolean,
    val isMuted: Boolean,
    val isEncryptedRoom: Boolean,
)

data class MatrixNotificationContent(
    val title: String,
    val body: String,
    val roomId: String,
    val eventId: String,
    val muted: Boolean,
)

/**
 * Decides whether one newly synced event should surface as a local
 * notification. Kept free of Android types so the muted-room rule, the
 * open-room suppression and event de-duplication are unit-testable.
 */
object MatrixNotificationPolicy {

    fun content(
        event: MatrixIncomingMessage,
        appForeground: Boolean,
        openRoomId: String?,
        seenEventIds: Set<String>,
    ): MatrixNotificationContent? {
        if (event.isOwn) return null
        if (event.eventId in seenEventIds) return null
        if (appForeground && openRoomId == event.roomId) return null

        val sender = event.senderName
            ?.takeIf { it.isNotBlank() }
            ?: event.senderId.substringBefore(':').removePrefix("@")
        val body = if (event.isMuted) {
            MUTED_BODY
        } else {
            "$sender: ${previewFor(event)}"
        }
        return MatrixNotificationContent(
            title = event.roomName.ifBlank { event.roomId },
            body = body,
            roomId = event.roomId,
            eventId = event.eventId,
            muted = event.isMuted,
        )
    }

    fun previewFor(event: MatrixIncomingMessage): String = when (event.kind) {
        MatrixMessageKind.IMAGE -> "[图片]"
        MatrixMessageKind.FILE -> "[文件]"
        MatrixMessageKind.ENCRYPTED -> "[加密消息]"
        MatrixMessageKind.NOTICE -> event.body.ifBlank { "[通知]" }
        MatrixMessageKind.TEXT,
        MatrixMessageKind.OTHER,
        -> event.body.ifBlank { "[消息]" }
    }

    const val MUTED_BODY = "新消息"
}
