package com.maodouchat.update

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import com.maodouchat.R
import com.maodouchat.notification.NotificationInfrastructure
import java.io.File

/**
 * 后台下载完成后的安装入口：用通知承载 PendingIntent，避免 Android 10+ 后台
 * 直接 startActivity 被 BAL 静默拦截。
 */
internal object AppUpdateInstallNotifier {
    private const val NOTIFICATION_ID = 7310

    @SuppressLint("MissingPermission")
    fun notifyReady(context: Context, apk: File): Boolean {
        if (!NotificationInfrastructure.canPostNotifications(context)) return false
        NotificationInfrastructure.ensureChannels(context)
        val notification = NotificationCompat.Builder(context, NotificationInfrastructure.CHANNEL_APP_UPDATES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.app_update_downloaded_title))
            .setContentText(context.getString(R.string.app_update_downloaded_body))
            .setContentIntent(installPendingIntent(context, apk))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        return try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    internal fun installPendingIntent(context: Context, apk: File): PendingIntent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
