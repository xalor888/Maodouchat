package com.maodouchat.feature.matrix.domain

import android.content.Context

/**
 * Lets the feature module ask the app shell to keep a foreground sync host
 * alive without depending on `:app` classes. `MatrixActivity` installs the
 * implementations; notification routing and notification content stay in the
 * host because they need the Activity's PendingIntent.
 */
object MatrixRuntimeHooks {
    @Volatile var startSyncService: ((Context) -> Unit)? = null
    @Volatile var stopSyncService: ((Context) -> Unit)? = null

    /** Updated by MatrixActivity so background sync notifications can be suppressed for the open room. */
    @Volatile var appForeground: Boolean = false
    @Volatile var openRoomId: String? = null

    fun start(context: Context) {
        startSyncService?.invoke(context.applicationContext)
    }

    fun stop(context: Context) {
        stopSyncService?.invoke(context.applicationContext)
    }
}
