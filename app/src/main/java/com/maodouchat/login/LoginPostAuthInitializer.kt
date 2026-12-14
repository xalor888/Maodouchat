package com.maodouchat.login

import android.app.Application
import com.maodouchat.ai.AiTaskReminderScheduler
import com.maodouchat.attachment.AttachmentTransferCoordinator
import com.maodouchat.crypto.SenderKeyRetryWorkScheduler
import com.maodouchat.push.PushKeepAlive
import com.maodouchat.push.PushRegistrationManager
import com.maodouchat.session.AppRuntime
import com.maodouchat.session.LoginWorkerReschedule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 登录成功后置初始化协调器（P1-UI-07）。
 *
 * 登录页在 `isLoggedIn = true` 后立刻 `popUpTo(LOGIN) { inclusive = true }` 销毁
 * `LoginViewModel`，`viewModelScope` 随之中止。推送注册/保活/AI 提醒/附件对账/
 * SenderKey 重试必须挂在 [scope]（生产为应用级 applicationScope）上继续跑完，
 * 不能绑定登录页生命周期。
 *
 * 每一步都是 best-effort：单步失败只记日志、不阻断后续；但 [CancellationException]
 * 必须原样向上抛（此前 `runCatching` 会把取消吞成普通 Log.w，掩盖真实中断）。
 */
class LoginPostAuthInitializer(
    private val steps: List<Step>,
    private val scope: CoroutineScope,
    private val logWarning: (String, Throwable?) -> Unit,
) {

    fun interface Step {
        suspend fun run()
    }

    /** 立即返回；实际步骤在 [scope] 上继续，调用方（登录页）销毁不影响。 */
    fun start() {
        scope.launch { runSteps() }
    }

    /** 顺序执行全部步骤。仅供 [start] 与回归测试使用。 */
    suspend fun runSteps() {
        steps.forEachIndexed { index, step ->
            try {
                step.run()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                logWarning("login post-auth step #$index failed", error)
            }
        }
    }
}

/**
 * 生产接线：步骤顺序与原 `LoginViewModel` 内联块一致，作用域固定为应用级，
 * 与登录页的 `viewModelScope` 完全解耦。
 */
fun loginPostAuthInitializer(application: Application): LoginPostAuthInitializer {
    val appContext = application.applicationContext
    return LoginPostAuthInitializer(
        steps = listOf(
            // P0-09：删库重建后可能留下已创建但未 start 的 runtime；登录钩子兜底。
            LoginPostAuthInitializer.Step { LoginAccess.ensureMessagingRuntimeStarted() },
            LoginPostAuthInitializer.Step { PushRegistrationManager.refreshRegistration(appContext) },
            // 9.3xx：登录成功后按设置恢复推送保活（Ideaura 式）
            LoginPostAuthInitializer.Step { PushKeepAlive.ensureForUser(appContext) },
            LoginPostAuthInitializer.Step { AiTaskReminderScheduler.ensureScheduled(appContext) },
            // P1-NOTIF-04：登出会取消周期 Worker，同进程重登必须重新注册（KEEP 幂等）。
            LoginPostAuthInitializer.Step { LoginWorkerReschedule.schedule(appContext) },
            LoginPostAuthInitializer.Step { AttachmentTransferCoordinator.reconcile(appContext) },
            LoginPostAuthInitializer.Step {
                SenderKeyRetryWorkScheduler.ensureScheduled(appContext)
                LoginAccess.senderKeyRetryManager.processDueTasks()
            },
        ),
        scope = AppRuntime.applicationScope,
        logWarning = { message, error -> android.util.Log.w(TAG, message, error) },
    )
}

private const val TAG = "LoginPostAuth"
