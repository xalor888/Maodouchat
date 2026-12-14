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

data class MatrixNotificationLabels(
    val image: String = "[图片]",
    val file: String = "[文件]",
    val encrypted: String = "[加密消息]",
    val notice: String = "[通知]",
    val message: String = "[消息]",
    val mutedBody: String = "新消息",
)

/**
 * Decides whether one newly synced event should surface as a local
 * notification. Kept free of Android types so the muted-room rule, the
 * open-room suppression and event de-duplication are unit-testable.
 */
object MatrixNotificationPolicy {

    /**
     * Global settings gate shared by the Matrix host. Per-room mute does not
     * drop the tray entry (phase-2 behaviour), but global off and DND do.
     */
    fun shouldDeliver(
        event: MatrixIncomingMessage,
        appForeground: Boolean,
        openRoomId: String?,
        notificationsEnabled: Boolean,
        inDnd: Boolean,
    ): Boolean {
        if (!notificationsEnabled || inDnd) return false
        if (event.isOwn) return false
        return !(appForeground && openRoomId == event.roomId)
    }

    fun content(
        event: MatrixIncomingMessage,
        appForeground: Boolean,
        openRoomId: String?,
        seenEventIds: Set<String>,
        previewEnabled: Boolean = true,
        labels: MatrixNotificationLabels = MatrixNotificationLabels(),
    ): MatrixNotificationContent? {
        if (event.isOwn) return null
        if (event.eventId in seenEventIds) return null
        if (appForeground && openRoomId == event.roomId) return null

        val sender = event.senderName
            ?.takeIf { it.isNotBlank() }
            ?: event.senderId.substringBefore(':').removePrefix("@")
        val body = when {
            event.isMuted -> labels.mutedBody
            !previewEnabled -> labels.mutedBody
            else -> "$sender: ${previewFor(event, labels)}"
        }
        return MatrixNotificationContent(
            title = event.roomName.ifBlank { event.roomId },
            body = body,
            roomId = event.roomId,
            eventId = event.eventId,
            muted = event.isMuted,
        )
    }

    fun previewFor(
        event: MatrixIncomingMessage,
        labels: MatrixNotificationLabels = MatrixNotificationLabels(),
    ): String = when (event.kind) {
        MatrixMessageKind.IMAGE -> labels.image
        MatrixMessageKind.FILE -> labels.file
        MatrixMessageKind.ENCRYPTED -> labels.encrypted
        MatrixMessageKind.NOTICE -> event.body.ifBlank { labels.notice }
        MatrixMessageKind.TEXT,
        MatrixMessageKind.OTHER,
        -> event.body.ifBlank { labels.message }
    }

    const val MUTED_BODY = "新消息"
}
