package com.maodouchat.ui.matrix

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import com.maodouchat.R
import com.maodouchat.feature.matrix.R as MatrixR
import com.maodouchat.feature.matrix.domain.MatrixIncomingMessage
import com.maodouchat.feature.matrix.domain.MatrixNotificationAccumulator
import com.maodouchat.feature.matrix.domain.MatrixNotificationLabels
import com.maodouchat.feature.matrix.domain.MatrixNotificationPolicy
import com.maodouchat.feature.matrix.domain.MatrixNotificationRoute
import com.maodouchat.feature.matrix.domain.MatrixRuntimeHooks
import com.maodouchat.domain.conversation.LocalNotificationSuppressPolicy
import com.maodouchat.domain.messaging.NotificationSoundPolicy
import com.maodouchat.notification.NotificationInfrastructure
import com.maodouchat.notification.NotificationPreferences
import com.maodouchat.util.RuntimeFlags
import java.util.Calendar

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
        NotificationInfrastructure.ensureChannels(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        // Phase 2 posted Matrix messages on a private channel. Phase 3 follows
        // the app-wide message channel (sound/vibration/preview settings).
        manager.deleteNotificationChannel(CHANNEL_MESSAGES)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_SYNC,
                context.getString(MatrixR.string.matrix_notification_sync_channel),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = context.getString(MatrixR.string.matrix_notification_sync_description)
                setShowBadge(false)
            },
        )
    }

    fun post(context: Context, event: MatrixIncomingMessage) {
        if (!seen.remember(event.eventId)) return
        NotificationInfrastructure.ensureChannels(context)
        val now = Calendar.getInstance()
        val inDnd = LocalNotificationSuppressPolicy.shouldSuppress(
            notificationsEnabled = true,
            dndStartHour = NotificationPreferences.dndStartHour(context),
            dndEndHour = NotificationPreferences.dndEndHour(context),
            hourOfDay = now.get(Calendar.HOUR_OF_DAY),
            dndRuntimeEnabled = RuntimeFlags.isEnabled(context, RuntimeFlags.DND),
            dndEnabled = NotificationPreferences.dndEnabled(context),
            startMinute = NotificationPreferences.dndStartMinute(context),
            endMinute = NotificationPreferences.dndEndMinute(context),
            currentMinute = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE),
        )
        if (
            !MatrixNotificationPolicy.shouldDeliver(
                event = event,
                appForeground = MatrixRuntimeHooks.appForeground,
                openRoomId = MatrixRuntimeHooks.openRoomId,
                notificationsEnabled = NotificationPreferences.notificationsEnabled(context),
                inDnd = inDnd,
            )
        ) {
            return
        }
        val content = MatrixNotificationPolicy.content(
            event = event,
            appForeground = MatrixRuntimeHooks.appForeground,
            openRoomId = MatrixRuntimeHooks.openRoomId,
            seenEventIds = emptySet(),
            // 与主应用一致：App 锁开启时通知正文同样脱敏，不只是看预览开关。
            previewEnabled = !NotificationInfrastructure.shouldHideSensitiveDetails(
                context,
                NotificationPreferences.previewEnabled(context),
            ),
            labels = notificationLabels(context),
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
        val countLine = context.resources.getQuantityString(
            MatrixR.plurals.matrix_notification_new_messages,
            merged.count,
            merged.count,
        )
        val notification = NotificationCompat.Builder(
            context,
            NotificationInfrastructure.CHANNEL_MESSAGES,
        )
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(merged.title)
            .setContentText(if (merged.count > 1) "$countLine · ${merged.body}" else merged.body)
            .setNumber(merged.count)
            .setSubText(if (merged.count > 1) countLine else null)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .setBigContentTitle(merged.title)
                    .bigText(merged.recentBodies.joinToString("\n")),
            )
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setGroup("matrix:${content.roomId}")
            .setSilent(
                merged.muted || !NotificationSoundPolicy.traySoundAllowed(
                    appInForeground = MatrixRuntimeHooks.appForeground,
                    // 主应用还叠加服务端通知声音开关（RuntimeFlags.NOTIFICATION_SOUND），
                    // Matrix 侧同样走 effectiveSoundEnabled，避免管理员关掉后仍然响。
                    preferenceSoundEnabled = NotificationInfrastructure.effectiveSoundEnabled(
                        context,
                        NotificationPreferences.soundEnabled(context),
                    ),
                ),
            )
            .build()
        // 与主应用 safeNotify 一致：权限在检查与投递之间被撤销时不崩进程。
        runCatching { manager.notify(content.roomId.hashCode(), notification) }
    }

    fun foregroundNotification(context: Context): android.app.Notification =
        NotificationCompat.Builder(context, CHANNEL_SYNC)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(MatrixR.string.matrix_notification_sync_title))
            .setContentText(context.getString(MatrixR.string.matrix_notification_sync_text))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(
                PendingIntent.getActivity(
                    context,
                    1001,
                    Intent(context, MatrixActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .build()

    private fun notificationLabels(context: Context) = MatrixNotificationLabels(
        image = context.getString(MatrixR.string.matrix_notification_preview_image),
        file = context.getString(MatrixR.string.matrix_notification_preview_file),
        encrypted = context.getString(MatrixR.string.matrix_notification_preview_encrypted),
        notice = context.getString(MatrixR.string.matrix_notification_preview_notice),
        message = context.getString(MatrixR.string.matrix_notification_preview_message),
        mutedBody = context.getString(MatrixR.string.matrix_notification_muted_body),
    )

    fun clearRoom(context: Context, roomId: String) {
        accumulator.remove(roomId)
        context.getSystemService(NotificationManager::class.java).cancel(roomId.hashCode())
    }
}
