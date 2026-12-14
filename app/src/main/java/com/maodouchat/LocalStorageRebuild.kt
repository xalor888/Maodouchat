package com.maodouchat

import android.util.Log
import com.maodouchat.ai.AiTaskReminderScheduler
import com.maodouchat.attachment.AttachmentTransferScheduler
import com.maodouchat.crypto.SenderKeyRetryWorkScheduler
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.session.LocalStorageRebuildCoordinator
import com.maodouchat.session.LocalStorageRebuildStep
import kotlinx.coroutines.runBlocking

/**
 * P0-09：把删库/换号重建从 `MaodouchatApp` 里抽出，保持一次性编排而不是散落副作用。
 *
 * SecureSessionManager 已在调用前 `AppDatabase.destroyDatabase()`；这里仍执行
 * close-instance 兜底，然后按固定顺序清空所有旧引用、打开新库并重启 V2 runtime。
 */
internal fun MaodouchatApp.rebuildLocalStorageLifecycle() {
    LocalStorageRebuildCoordinator(
        stopMessagingRuntime = {
            runCatching { runBlocking { _messagingV2Runtime?.stop() } }
            _messagingV2Runtime = null
        },
        stopSenderKeyRetry = {
            runCatching { _senderKeyRetryManager?.stop() }
            _senderKeyRetryManager = null
        },
        cancelBackgroundWork = {
            runCatching { SenderKeyRetryWorkScheduler.cancelAll(this) }
            runCatching { AiTaskReminderScheduler.cancelAll(this) }
            runCatching { AttachmentTransferScheduler.cancelAll(this) }
            runCatching { com.maodouchat.util.MediaCache.cleanupReturningBytes(this) }
            runCatching { clearCoilImageCaches() }
        },
        closeDatabase = {
            runCatching { AppDatabase.closeInstance() }
        },
        clearReferences = {
            _database = null
            _signalProtocol = null
            _secureSessionManager = null
            _imageOcrAutoIndexer = null
            _secretConversationController?.dispose()
            _secretConversationController = null
            sendFacadeCache.clear()
            repositoryCache.clear()
        },
        openDatabase = {
            database
        },
        startRuntime = {
            ensureMessagingRuntimeStarted()
        },
        onStep = { step ->
            Log.i(TAG, "rebuildLocalStorage step=$step")
        },
        onFailure = { step, error ->
            Log.w(TAG, "rebuildLocalStorage step=$step failed", error)
        },
    ).rebuild()
}

private const val TAG = "MaodouchatApp"
