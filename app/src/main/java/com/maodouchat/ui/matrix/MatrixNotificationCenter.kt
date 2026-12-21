package com.maodouchat.ui.matrix

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import com.maodouchat.feature.matrix.domain.MatrixIncomingMessage
import com.maodouchat.feature.matrix.domain.MatrixNotificationAccumulator
import com.maodouchat.feature.matrix.domain.MatrixNotificationPolicy
import com.maodouchat.feature.matrix.domain.MatrixNotificationRoute
import com.maodouchat.feature.matrix.domain.MatrixRuntimeHooks

/**
 * Builds and posts local Matrix notifications. The decision logic lives in the
 * feature module ([MatrixNotificationPolicy]) and is unit-tested there; this
 * class only supplies Android notification plumbing and the room deep link.
 */
object MatrixNotificationCenter {

    const val EXTRA_ROOM_ID = "com.maodouchat.matrix.extra.ROOM_ID"
    const val CHANNEL_MESSAGES = "matrix_messages"
    const val CHANNEL_SYNC = "matrix_sync"
    private const val MAX_SEEN = 200
    private val accumulator = MatrixNotificationAccumulator()

    private val seen = object : LinkedHashSet<String>() {
        fun remember(id: String): Boolean {
            if (!add(id)) return false
            if (size > MAX_SEEN) remove(first())
            return true
        }
    }

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_MESSAGES,
                "Matrix 消息",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Matrix 房间的新消息"
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_SYNC,
                "Matrix 后台同步",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "保持 Matrix 端到端加密会话在线"
                setShowBadge(false)
            },
        )
    }

    fun post(context: Context, event: MatrixIncomingMessage) {
        if (!seen.remember(event.eventId)) return
        val content = MatrixNotificationPolicy.content(
            event = event,
            appForeground = MatrixRuntimeHooks.appForeground,
            openRoomId = MatrixRuntimeHooks.openRoomId,
            seenEventIds = emptySet(),
        ) ?: return
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return

        val intent = Intent(context, MatrixActivity::class.java).apply {
            putExtra(EXTRA_ROOM_ID, content.roomId)
            data = MatrixNotificationRoute.deepLink(content.roomId).toUri()
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pending = PendingIntent.getActivity(
            context,
            content.roomId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val merged = accumulator.add(content)
        val countLine = "${merged.count} 条新消息"
        val notification = Notification.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(merged.title)
            .setContentText(if (merged.count > 1) "$countLine · ${merged.body}" else merged.body)
            .setNumber(merged.count)
            .setSubText(if (merged.count > 1) countLine else null)
            .setStyle(
                Notification.InboxStyle()
                    .setBigContentTitle(merged.title)
                    .apply { merged.recentBodies.forEach(::addLine) }
                    .setSummaryText(if (merged.count > 1) countLine else null),
            )
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setGroup("matrix:${content.roomId}")
            .build()
        manager.notify(content.roomId.hashCode(), notification)
    }

    fun foregroundNotification(context: Context): Notification =
        Notification.Builder(context, CHANNEL_SYNC)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Matrix 同步中")
            .setContentText("端到端加密会话在后台保持在线")
            .setOngoing(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    context,
                    1001,
                    Intent(context, MatrixActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .build()

    fun clearRoom(context: Context, roomId: String) {
        accumulator.remove(roomId)
        context.getSystemService(NotificationManager::class.java).cancel(roomId.hashCode())
    }
}
