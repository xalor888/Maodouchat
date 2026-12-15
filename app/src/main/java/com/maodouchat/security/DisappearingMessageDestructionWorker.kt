package com.maodouchat.security

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.maodouchat.MaodouchatApp
import com.maodouchat.network.TokenManager
import java.util.concurrent.TimeUnit

/**
 * M10: 阅后即焚消息到期持久化自毁 Worker。
 *
 * 即使应用被杀、设备重启，WorkManager 也会确保在到期时刻（或开机后立即）执行清理，
 * 彻底消除私密消息因未打开页面而永久驻留磁盘的风险。
 */
class DisappearingMessageDestructionWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? MaodouchatApp ?: return Result.failure()
        val expectedOwnerId = inputData.getString(KEY_OWNER_USER_ID)
        val liveUserId = TokenManager.getInstance(app).getUserId()

        // 账号隔离：登出后 liveUserId 为空必须早退；指定 owner 与当前账号不一致也不执行。
        if (!DisappearingMessageDestructionPolicy.shouldScan(expectedOwnerId, liveUserId)) {
            if (!liveUserId.isNullOrBlank() && !expectedOwnerId.isNullOrBlank()) {
                Log.w(TAG, "Worker ownerUserId mismatch ($expectedOwnerId vs $liveUserId), skipping")
            }
            return Result.success()
        }

        return try {
            val purged = app.secretConversationController.purgeExpiredMessages()
            if (purged.isNotEmpty()) {
                Log.i(TAG, "Disappearing messages destroyed: ${purged.size} messages")
            }
            Result.success()
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e(TAG, "Failed to purge disappearing messages", error)
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "DisappearingDestruction"
        private const val WORK_PREFIX = "disappearing_destruction"
        internal const val TAG_ALL = "disappearing_messages"
        private const val TAG_DEADLINE_PREFIX = "disappearing_deadline_at_"
        const val KEY_CHAT_ID = "chat_id"
        const val KEY_OWNER_USER_ID = "owner_user_id"

        private val scheduleLock = Any()

        /**
         * 按「最早到期」调度同一 chat（或 global）的销毁任务：
         * 已有更早到期的 pending 任务时保留它（KEEP），不让更晚到期的调度把它替换掉；
         * 新到期更早时才 REPLACE 提前销毁。绝对到期时间写入 tag，用于比较。
         */
        fun schedule(context: Context, delayMs: Long, chatId: String? = null, ownerUserId: String? = null) {
            val safeDelay = delayMs.coerceAtLeast(0L)
            val deadlineAt = System.currentTimeMillis() + safeDelay
            val data = Data.Builder().apply {
                if (!chatId.isNullOrBlank()) putString(KEY_CHAT_ID, chatId)
                if (!ownerUserId.isNullOrBlank()) putString(KEY_OWNER_USER_ID, ownerUserId)
            }.build()

            val uniqueName = if (!chatId.isNullOrBlank()) {
                "${WORK_PREFIX}_$chatId"
            } else {
                "${WORK_PREFIX}_global"
            }

            val request = OneTimeWorkRequestBuilder<DisappearingMessageDestructionWorker>()
                .setInitialDelay(safeDelay, TimeUnit.MILLISECONDS)
                .setInputData(data)
                .addTag(TAG_ALL)
                .addTag("$TAG_DEADLINE_PREFIX$deadlineAt")
                .build()

            synchronized(scheduleLock) {
                val workManager = WorkManager.getInstance(context.applicationContext)
                val pending = workManager.getWorkInfosForUniqueWork(uniqueName).get()
                    .filter { info ->
                        info.state == WorkInfo.State.ENQUEUED ||
                            info.state == WorkInfo.State.BLOCKED ||
                            info.state == WorkInfo.State.RUNNING
                    }
                val keepExisting = pending.any { info ->
                    info.state == WorkInfo.State.RUNNING ||
                        info.deadlineAt()?.let { it <= deadlineAt } == true
                }
                workManager.enqueueUniqueWork(
                    uniqueName,
                    if (keepExisting) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE,
                    request
                ).result.get()
            }
        }

        private fun WorkInfo.deadlineAt(): Long? =
            tags.firstNotNullOfOrNull { tag ->
                tag.takeIf { it.startsWith(TAG_DEADLINE_PREFIX) }
                    ?.removePrefix(TAG_DEADLINE_PREFIX)
                    ?.toLongOrNull()
            }

        fun cancel(context: Context, chatId: String? = null) {
            val uniqueName = if (!chatId.isNullOrBlank()) {
                "${WORK_PREFIX}_$chatId"
            } else {
                "${WORK_PREFIX}_global"
            }
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(uniqueName)
        }

        /** 登出/换号：取消全部账号的到期销毁任务，避免下一个账号启动后误跑旧任务。 */
        fun cancelAll(context: Context) {
            WorkManager.getInstance(context.applicationContext).cancelAllWorkByTag(TAG_ALL)
        }
    }
}

internal object DisappearingMessageDestructionPolicy {
    fun shouldScan(expectedOwnerId: String?, liveUserId: String?): Boolean {
        if (liveUserId.isNullOrBlank()) return false
        return expectedOwnerId.isNullOrBlank() || expectedOwnerId == liveUserId
    }
}
