package com.maodouchat.bootstrap

import android.util.Log
import com.maodouchat.MaodouchatApp
import com.maodouchat.ai.AiTaskReminderScheduler
import com.maodouchat.attachment.AttachmentTransferCoordinator
import com.maodouchat.network.TokenManager
import com.maodouchat.notification.MessageNotificationService
import com.maodouchat.security.BackgroundSessionGate
import com.maodouchat.util.ClientPrefsSync
import com.maodouchat.util.MediaCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val SIGNAL_KEY_MAINTENANCE_INTERVAL_MS = 6L * 60 * 60 * 1000
internal const val EXPIRED_MESSAGE_CLEANUP_INTERVAL_MS = 5L * 60 * 1000
internal const val MEDIA_CACHE_CLEANUP_INTERVAL_MS = 6L * 60 * 60 * 1000
internal const val EXPIRED_MESSAGE_CHUNK_SIZE = 900

internal data class ColdStartSessionSnapshot(
    val userId: String?,
    val token: String?,
    val isLoggedIn: Boolean,
)

internal interface SignalKeyMaintenanceOps {
    suspend fun initialize(token: String?, userId: String)
    suspend fun replenishPreKeysIfNeeded(token: String?, userId: String)
    suspend fun rotateSignedPreKeyIfNeeded(token: String?, userId: String)
}

/**
 * 复用冷启动与周期维护两条路径的 Signal 密钥维护逻辑，
 * 在每个挂起点前复核会话世代与归属，并原样重抛 [CancellationException]。
 */
internal suspend fun maintainSignalKeys(
    token: String?,
    expectedUserId: String,
    includeInitialize: Boolean,
    stillCurrent: () -> Boolean,
    ops: SignalKeyMaintenanceOps,
    logWarning: (String, Throwable) -> Unit,
): Boolean {
    if (!stillCurrent()) return false
    if (includeInitialize) {
        val initialized = runSuspendBestEffort("Signal restore on cold start failed", logWarning) {
            ops.initialize(token, expectedUserId)
        }
        if (!initialized) return stillCurrent()
    }
    if (!stillCurrent()) return false
    runSuspendBestEffort("PreKey replenish failed", logWarning) {
        ops.replenishPreKeysIfNeeded(token, expectedUserId)
    }
    if (!stillCurrent()) return false
    runSuspendBestEffort("SignedPreKey rotation failed", logWarning) {
        ops.rotateSignedPreKeyIfNeeded(token, expectedUserId)
    }
    return stillCurrent()
}

internal class ColdStartInitializer(
    private val warmDatabase: () -> Unit,
    private val warmSignalProtocol: () -> Unit,
    private val startMessagingRuntime: () -> Unit,
    private val readSession: () -> ColdStartSessionSnapshot,
    private val mayContinue: (expectedUserId: String) -> Boolean,
    private val signalKeyOps: SignalKeyMaintenanceOps,
    private val startSenderKeyRetry: () -> Unit,
    private val ensureAiTaskReminders: () -> Unit,
    private val reconcileAttachmentTransfers: suspend () -> Unit,
    private val syncMessagingV2: suspend () -> Unit,
    private val pullAndApplyClientPrefs: suspend () -> Unit,
    private val runImageOcrOnce: suspend () -> Unit,
    private val logWarning: (String, Throwable) -> Unit = { _, _ -> },
) {
    suspend fun run() {
        warmDatabase()
        warmSignalProtocol()
        startMessagingRuntime()

        val session = readSession()
        val ownerUserId = session.userId?.takeIf(String::isNotBlank)
        val hasLoggedInSession = ownerUserId != null && session.isLoggedIn
        if (hasLoggedInSession) {
            val stillValid = maintainSignalKeys(
                token = session.token,
                expectedUserId = ownerUserId,
                includeInitialize = true,
                stillCurrent = { mayContinue(ownerUserId) },
                ops = signalKeyOps,
                logWarning = logWarning,
            )
            if (!stillValid) return
        }

        startSenderKeyRetry()
        ensureAiTaskReminders()
        reconcileAttachmentTransfers()

        if (!hasLoggedInSession) return
        if (!mayContinue(ownerUserId)) return
        runSuspendBestEffort("cold-start v2 convergence failed", logWarning) {
            syncMessagingV2()
        }
        if (!mayContinue(ownerUserId)) return
        runSuspendBestEffort("cold-start client prefs pull failed", logWarning) {
            pullAndApplyClientPrefs()
        }
        if (!mayContinue(ownerUserId)) return
        runSuspendBestEffort("auto image OCR scan failed", logWarning) {
            runImageOcrOnce()
        }
    }
}

internal class ExpiredMessageCleaner(
    private val currentLoggedInUserId: () -> String?,
    private val mayContinue: (expectedUserId: String) -> Boolean,
    private val nowMs: () -> Long,
    private val getExpiredMessageIds: suspend (Long) -> List<String>,
    private val getChatIdsForMessages: suspend (List<String>) -> List<String>,
    private val deleteMessagesByIds: suspend (List<String>) -> Unit,
    private val deleteCachedMedia: (String) -> Unit,
    private val deleteNotificationItems: (List<String>) -> Unit,
    private val cancelMessageNotification: (String) -> Unit,
    private val chunkSize: Int = EXPIRED_MESSAGE_CHUNK_SIZE,
) {
    suspend fun cleanOnce(): Int {
        val ownerUserId = currentLoggedInUserId()?.takeIf(String::isNotBlank) ?: return 0
        if (!mayContinue(ownerUserId)) return 0
        val expiredIds = getExpiredMessageIds(nowMs())
        if (expiredIds.isEmpty()) return 0
        if (!mayContinue(ownerUserId)) return 0
        val expiredChatIds = expiredIds
            .chunked(chunkSize)
            .flatMap { chunk -> getChatIdsForMessages(chunk) }
            .distinct()
        if (!mayContinue(ownerUserId)) return 0
        expiredIds.chunked(chunkSize).forEach { chunk ->
            deleteMessagesByIds(chunk)
        }
        expiredIds.forEach(deleteCachedMedia)
        if (mayContinue(ownerUserId)) {
            try {
                deleteNotificationItems(expiredIds)
            } catch (_: Throwable) {
            }
            try {
                expiredChatIds.forEach(cancelMessageNotification)
            } catch (_: Throwable) {
            }
        }
        return expiredIds.size
    }
}

internal fun launchPeriodicMaintenance(
    scope: CoroutineScope,
    intervalMs: Long,
    failureMessage: String,
    logWarning: (String, Throwable) -> Unit,
    action: suspend () -> Unit,
) = scope.launch {
    while (isActive) {
        delay(intervalMs)
        runSuspendBestEffort(failureMessage, logWarning, action)
    }
}

internal fun startAppBackgroundMaintenance(app: MaodouchatApp) {
    val scope = app.applicationScope
    val logWarning: (String, Throwable) -> Unit = { message, error ->
        Log.w(TAG, message, error)
    }
    val signalKeyOps = object : SignalKeyMaintenanceOps {
        override suspend fun initialize(token: String?, userId: String) {
            app.signalProtocol.initialize(token, userId)
        }

        override suspend fun replenishPreKeysIfNeeded(token: String?, userId: String) {
            app.signalProtocol.replenishPreKeysIfNeeded(token, userId)
        }

        override suspend fun rotateSignedPreKeyIfNeeded(token: String?, userId: String) {
            app.signalProtocol.rotateSignedPreKeyIfNeeded(token, userId)
        }
    }

    scope.launch {
        ColdStartInitializer(
            warmDatabase = { app.database },
            warmSignalProtocol = { app.signalProtocol },
            startMessagingRuntime = { app.messagingV2Runtime.start() },
            readSession = {
                val tokenManager = TokenManager.getInstance(app)
                ColdStartSessionSnapshot(
                    userId = tokenManager.getUserId(),
                    token = tokenManager.getToken(),
                    isLoggedIn = tokenManager.isLoggedIn(),
                )
            },
            mayContinue = { ownerUserId ->
                BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId)
            },
            signalKeyOps = signalKeyOps,
            startSenderKeyRetry = { app.senderKeyRetryManager.start(scope) },
            ensureAiTaskReminders = { AiTaskReminderScheduler.ensureScheduled(app) },
            reconcileAttachmentTransfers = { AttachmentTransferCoordinator.reconcile(app) },
            syncMessagingV2 = { app.messagingV2Runtime.syncNow() },
            pullAndApplyClientPrefs = { ClientPrefsSync.pullAndApply(app) },
            runImageOcrOnce = { app.imageOcrAutoIndexer.runOnce() },
            logWarning = logWarning,
        ).run()
    }

    launchPeriodicMaintenance(
        scope = scope,
        intervalMs = SIGNAL_KEY_MAINTENANCE_INTERVAL_MS,
        failureMessage = "Signal key maintenance failed",
        logWarning = logWarning,
    ) {
        val tokenManager = TokenManager.getInstanceOrNull() ?: return@launchPeriodicMaintenance
        if (!tokenManager.isLoggedIn()) return@launchPeriodicMaintenance
        val token = tokenManager.getToken()?.takeIf(String::isNotBlank) ?: return@launchPeriodicMaintenance
        val ownerUserId = tokenManager.getUserId()?.takeIf(String::isNotBlank) ?: return@launchPeriodicMaintenance
        maintainSignalKeys(
            token = token,
            expectedUserId = ownerUserId,
            includeInitialize = false,
            stillCurrent = { BackgroundSessionGate.mayContinue(ownerUserId) },
            ops = signalKeyOps,
            logWarning = logWarning,
        )
    }

    val expiredMessageCleaner = ExpiredMessageCleaner(
        currentLoggedInUserId = {
            val tokenManager = TokenManager.getInstanceOrNull()
            if (tokenManager != null && tokenManager.isLoggedIn()) tokenManager.getUserId() else null
        },
        mayContinue = { ownerUserId ->
            BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId)
        },
        nowMs = System::currentTimeMillis,
        getExpiredMessageIds = { now -> app.database.messageDao().getExpiredMessageIds(now) },
        getChatIdsForMessages = { chunk ->
            app.database.messageDao().getMessagesByIds(chunk).map { entity -> entity.chatId }
        },
        deleteMessagesByIds = { chunk -> app.database.messageDao().deleteMessagesByIds(chunk) },
        deleteCachedMedia = { messageId -> MediaCache.deleteCachedMediaForMessage(app, messageId) },
        deleteNotificationItems = { ids -> app.notificationCenter.deleteItemsForMessages(ids) },
        cancelMessageNotification = { chatId -> MessageNotificationService.cancelMessage(app, chatId) },
    )

    launchPeriodicMaintenance(
        scope = scope,
        intervalMs = EXPIRED_MESSAGE_CLEANUP_INTERVAL_MS,
        failureMessage = "Expired message cleanup failed",
        logWarning = logWarning,
    ) {
        expiredMessageCleaner.cleanOnce()
    }

    launchPeriodicMaintenance(
        scope = scope,
        intervalMs = MEDIA_CACHE_CLEANUP_INTERVAL_MS,
        failureMessage = "Media cache cleanup failed",
        logWarning = logWarning,
    ) {
        withContext(Dispatchers.IO) {
            MediaCache.cleanup(app)
        }
    }
}

private suspend fun runSuspendBestEffort(
    failureMessage: String,
    logWarning: (String, Throwable) -> Unit,
    block: suspend () -> Unit,
): Boolean = try {
    block()
    true
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Exception) {
    logWarning(failureMessage, error)
    false
}

private const val TAG = "MaodouchatApp"
