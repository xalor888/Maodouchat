package com.maodouchat.ui.matrix

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import com.maodouchat.feature.matrix.data.MatrixRustSdk
import com.maodouchat.feature.matrix.domain.MatrixSdkResult
import com.maodouchat.feature.matrix.domain.MatrixSessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps the Matrix Rust SDK sync service alive while the app is backgrounded,
 * and turns new decrypted timeline events into local notifications.
 *
 * The MatrixActivity owns the UI-facing client lifecycle; this service only
 * calls the idempotent `MatrixRustSdk.start` with the persisted session.
 */
class MatrixSyncService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var collectJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        MatrixNotificationCenter.createChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(
            FOREGROUND_ID,
            MatrixNotificationCenter.foregroundNotification(this),
        )
        if (collectJob == null) {
            collectJob = scope.launch {
                val session = MatrixSessionStore(applicationContext).load()
                if (session == null) {
                    stopSelf()
                    return@launch
                }
                when (val started = MatrixRustSdk.start(applicationContext, session)) {
                    is MatrixSdkResult.Failure -> {
                        android.util.Log.w("MatrixSyncService", "SDK start failed: ${started.reason}")
                        stopSelf()
                    }
                    is MatrixSdkResult.Success -> Unit
                }
                MatrixRustSdk.incomingMessages.collect { event ->
                    MatrixNotificationCenter.post(applicationContext, event)
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        collectJob?.cancel()
        collectJob = null
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val FOREGROUND_ID = 4101

        fun start(context: Context) {
            val intent = Intent(context, MatrixSyncService::class.java)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MatrixSyncService::class.java))
        }
    }
}
