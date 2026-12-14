package com.maodouchat.security

import android.content.Context
import android.util.Log
import androidx.work.WorkManager
import com.maodouchat.MaodouchatApp
import com.maodouchat.ai.AiTaskReminderScheduler
import com.maodouchat.attachment.AttachmentTransferScheduler
import com.maodouchat.crypto.SenderKeyRetryWorkScheduler
import com.maodouchat.widget.ConversationWidgetData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

/**
 * P1-NOTIF-04：登出/换号的运行期拆除。
 *
 * 旧实现把「停 V2 runtime / SenderKeyRetryManager / 取消周期 Worker」放在
 * `rebuildLocalStorage()`，而它在 `AppDatabase.destroyDatabase()` 之后才执行——
 * 运行中的协程仍持有已关闭库的 DAO 引用。现在先停 runtime、再取消 Worker、最后才删库。
 */
internal object SessionPurgeTeardown {

    private const val TAG = "SessionPurgeTeardown"

    /** 停止进程内消息 runtime 与 SenderKey 重试执行器；重复调用安全。 */
    fun stopRuntime(context: Context) {
        val app = context.applicationContext as? MaodouchatApp ?: return
        runCatching { runBlocking { app._messagingV2Runtime?.stop() } }
        app._messagingV2Runtime = null
        runCatching { app._senderKeyRetryManager?.stop() }
        app._senderKeyRetryManager = null
    }

    /** 取消账号相关后台 Worker；`destroyEncryptedDatabase` 为 false 时保留 SenderKey 重试。 */
    fun cancelWorkers(context: Context, destroyEncryptedDatabase: Boolean) {
        if (destroyEncryptedDatabase) {
            quiet("cancel SenderKey retry work") { SenderKeyRetryWorkScheduler.cancelAll(context) }
        }
        quiet("cancel AI task reminder work") { AiTaskReminderScheduler.cancelAll(context) }
        quiet("cancel attachment transfer work") { AttachmentTransferScheduler.cancelAll(context) }
        quiet("cancel background work") {
            WorkManager.getInstance(context.applicationContext).apply {
                cancelUniqueWork("maodouchat_backlog_sync")
                cancelUniqueWork("secret_surface_watchdog")
            }
            DisappearingMessageDestructionWorker.cancelAll(context)
        }
    }

    /** 登出后让桌面小组件进入 signed-out 空态，避免继续展示上一账号会话。 */
    fun refreshWidgets(context: Context) {
        quiet("refresh conversation widget") { ConversationWidgetData.refreshAll(context) }
    }

    private fun quiet(label: String, block: () -> Unit) {
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Failed to $label during local purge", error)
        }
    }
}

/**
 * 删除加密库的固定顺序契约：停 runtime → 停/取消 Worker → 删库 → 刷新小组件。
 * 任何新增拆除动作都必须排在 `destroyDatabase` 之前。
 */
internal class SessionPurgeSequence(
    private val stopRuntime: () -> Unit,
    private val cancelWorkers: () -> Unit,
    private val destroyDatabase: () -> Unit,
    private val refreshWidgets: () -> Unit,
) {
    fun execute() {
        stopRuntime()
        cancelWorkers()
        destroyDatabase()
        refreshWidgets()
    }
}
