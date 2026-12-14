package com.maodouchat.session

import android.content.Context
import com.maodouchat.security.SecretSurfaceWatchdogWorker
import com.maodouchat.sync.BacklogSyncWorker

/**
 * P1-NOTIF-04：登出会取消两个周期 Worker，同进程再登录时 MainActivity.onCreate
 * 不会重跑，必须在登录成功后重新注册（两者都用 ExistingPeriodicWorkPolicy.KEEP，幂等）。
 */
internal object LoginWorkerReschedule {
    fun schedule(context: Context) {
        runCatching { SecretSurfaceWatchdogWorker.schedule(context) }
        runCatching { BacklogSyncWorker.schedule(context) }
    }
}
