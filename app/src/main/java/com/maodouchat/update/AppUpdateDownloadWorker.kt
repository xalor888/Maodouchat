package com.maodouchat.update

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.maodouchat.MaodouchatApp
import com.maodouchat.core.model.AppUpdateDownloadRetryPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * P09：下载并校验官服 APK；成功后弹出系统安装器。
 * 可重试错误（网络/HTTP）走 [Result.retry]；校验失败不重试。
 */
class AppUpdateDownloadWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val apkUrl = inputData.getString(AppUpdateDownloadScheduler.KEY_APK_URL)
            ?.takeIf(String::isNotBlank)
            ?: return fail("apk_url_missing")
        val sha256 = inputData.getString(AppUpdateDownloadScheduler.KEY_SHA256).orEmpty()
        val versionCode = inputData.getInt(AppUpdateDownloadScheduler.KEY_VERSION_CODE, 0)
        val outcome = OfficialApkInstaller.downloadAndVerify(
            context = applicationContext,
            apkUrl = apkUrl,
            expectedSha256 = sha256,
            expectedVersionCode = versionCode,
            onProgress = { percent ->
                setProgress(AppUpdateDownloadScheduler.progressData(percent))
            },
        )
        if (outcome.isFailure) {
            val error = outcome.exceptionOrNull() ?: IllegalStateException("download_failed")
            val code = error.message.orEmpty()
            return if (AppUpdateDownloadRetryPolicy.isRetryable(error) && runAttemptCount < 3) {
                Result.retry()
            } else {
                fail(code.ifBlank { "download_failed" })
            }
        }
        val file = outcome.getOrNull() ?: return fail("download_failed")
        return if (MaodouchatApp.appInForeground) {
            // 前台由用户直接看到安装器；后台走通知 PendingIntent，避免 BAL 拦截。
            withContext(Dispatchers.Main) {
                OfficialApkInstaller.promptInstall(applicationContext, file)
            }
            Result.success()
        } else if (AppUpdateInstallNotifier.notifyReady(applicationContext, file)) {
            Result.success()
        } else {
            fail("install_notification_unavailable")
        }
    }

    private suspend fun fail(code: String): Result {
        setProgress(AppUpdateDownloadScheduler.failureData(code))
        return Result.failure(AppUpdateDownloadScheduler.failureData(code))
    }
}
