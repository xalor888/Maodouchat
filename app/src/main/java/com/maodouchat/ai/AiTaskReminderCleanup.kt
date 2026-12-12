package com.maodouchat.ai

import android.content.Context
import android.util.Log
import com.maodouchat.MaodouchatApp
import com.maodouchat.data.local.dao.AiTaskDao
import com.maodouchat.notification.ReminderNotificationService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 打开「AI 待办」页时的提醒清理：整会话清托盘 + 只回收「已结算」任务的残留作业。
 *
 * 打开页面不等于放弃未来提醒：
 * - 托盘通知：用户已经看见的那条，打开页面就清掉（含分组 summary），保留原语义；
 * - WorkManager 作业：只取消 remindedAt != null（提醒已发过）或 isCompleted 的任务。
 *   未到期（dueAt 还在未来）且 remindedAt == null 的任务一律不动——那是用户还没收到的
 *   未来提醒；取消后要等下次 6 小时对账或冷启动 ensureScheduled 才会重排，期间到点不响。
 * - 已到期但还没成功发出的（dueAt <= now && remindedAt == null）：同样保留。它马上就要
 *   触发；即使失败也由 Worker 自己按退避重排，不需要「看一眼列表」来替它取消。
 *
 * 第 20 轮修复的病：此前这里对 getIdsByChatId 的全部 id 逐个 cancelTask，
 * 把未来提醒也一并撤销。回归测试：AiTaskReminderCleanupTest。
 */
object AiTaskReminderCleanup {

    /** 清理依赖：取「已结算」任务 id、取消单任务（作业 + 该条托盘）、清整会话托盘。 */
    internal interface Port {
        suspend fun settledTaskIds(chatId: String): List<String>?
        fun cancelTask(context: Context, taskId: String)
        fun clearChatTray(context: Context, chatId: String)
    }

    internal val productionPort: Port = object : Port {
        override suspend fun settledTaskIds(chatId: String): List<String>? =
            daoProvider()?.getSettledIdsByChatId(chatId)

        override fun cancelTask(context: Context, taskId: String) =
            AiTaskReminderScheduler.cancelTask(context, taskId)

        override fun clearChatTray(context: Context, chatId: String) =
            ReminderNotificationService.cancelAiTaskRemindersForChat(context, chatId)
    }

    internal var port: Port = productionPort

    /** 进程早期/测试环境可能还没有 App 单例；拿不到就降级为「只清托盘」。 */
    internal val defaultDaoProvider: () -> AiTaskDao? = {
        runCatching { MaodouchatApp.instance.database.aiTaskDao() }.getOrNull()
    }
    internal var daoProvider: () -> AiTaskDao? = defaultDaoProvider

    internal val defaultLauncher: ((suspend () -> Unit) -> Unit) = { block -> launchDefault(block) }
    internal var launcher: ((suspend () -> Unit) -> Unit) = defaultLauncher

    fun cancelForChatAsync(context: Context, chatId: String) {
        if (chatId.isBlank()) return
        val appContext = context.applicationContext
        launcher {
            try {
                val ids = runCatching { port.settledTaskIds(chatId) }.getOrNull().orEmpty()
                ids.forEach { taskId ->
                    runCatching { port.cancelTask(appContext, taskId) }
                        .onFailure { Log.w(TAG, "cancel reminder work failed", it) }
                }
                port.clearChatTray(appContext, chatId)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "cancel reminders failed", error)
            }
        }
    }

    private fun launchDefault(block: suspend () -> Unit) {
        val scope = runCatching { MaodouchatApp.instance.applicationScope }.getOrNull()
        (scope ?: fallbackScope).launch { block() }
    }

    private val fallbackScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private const val TAG = "AiTaskReminderCleanup"
}
