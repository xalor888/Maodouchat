package com.maodouchat.bootstrap

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.util.Log
import com.maodouchat.MainActivity
import com.maodouchat.MaodouchatApp
import com.maodouchat.call.CallSystemIntegration
import com.maodouchat.di.AccountSessionComponent
import com.maodouchat.domain.messaging.TypingPresenceStore
import com.maodouchat.network.ApiConfig
import com.maodouchat.network.ServerIdentity
import com.maodouchat.network.TokenManager
import com.maodouchat.network.WebSocketClient
import com.maodouchat.notification.NotificationInfrastructure
import com.maodouchat.perf.StartupTracer
import com.maodouchat.plugin.PluginRegistry
import com.maodouchat.push.PushKeepAlive
import com.maodouchat.push.PushRegistrationManager
import com.maodouchat.security.FakeChatManager
import kotlinx.coroutines.launch

/**
 * 主进程同步启动阶段契约。
 *
 * 顺序本身是依赖契约：
 * - `INIT_API_CONFIG` 必须早于服务器身份拉取与 `REBUILD_IMAGE_LOADER`；
 * - `INIT_TOKEN_MANAGER` 必须早于实时连接安装、启动器恢复与图片鉴权头读取；
 * - `INSTALL_WEB_SOCKET_CLIENT` 必须早于 `START_WEB_SOCKET_EVENT_BRIDGE`。
 */
internal enum class AppBootstrapStep {
    RESET_AUDIO_MODE,
    INIT_API_CONFIG,
    LOAD_PLUGINS,
    REFRESH_SERVER_IDENTITY,
    INIT_TOKEN_MANAGER,
    INSTALL_WEB_SOCKET_CLIENT,
    START_WEB_SOCKET_EVENT_BRIDGE,
    SCHEDULE_PUSH_REGISTRATION,
    RESTORE_LAUNCHER_COMPONENT,
    MARK_APPLICATION_INIT,
    REBUILD_IMAGE_LOADER,
    ENSURE_NOTIFICATION_CHANNELS,
    ENSURE_PUSH_KEEP_ALIVE,
    REGISTER_PHONE_ACCOUNT,
    START_TYPING_PRESENCE,
}

/**
 * 可单测的主进程同步启动编排器，将 `MaodouchatApp.onCreate()` 中的
 * 依赖初始化顺序与容错策略显式化。
 */
internal class AppBootstrapCoordinator(
    private val resetAudioMode: () -> Unit,
    private val initApiConfig: () -> Unit,
    private val loadPlugins: () -> Unit,
    private val refreshServerIdentity: () -> Unit,
    private val initTokenManager: () -> Unit,
    private val installWebSocketClient: () -> Unit,
    private val startWebSocketEventBridge: () -> Unit,
    private val schedulePushRegistration: () -> Unit,
    private val restoreLauncherComponent: () -> Unit,
    private val markApplicationInit: () -> Unit,
    private val rebuildImageLoader: () -> Unit,
    private val ensureNotificationChannels: () -> Unit,
    private val ensurePushKeepAlive: () -> Unit,
    private val registerPhoneAccount: () -> Unit,
    private val startTypingPresence: () -> Unit,
    private val onStep: (AppBootstrapStep) -> Unit = {},
    private val onFailure: (AppBootstrapStep, Throwable) -> Unit = { _, _ -> },
) {
    fun run() {
        executeBestEffort(AppBootstrapStep.RESET_AUDIO_MODE, resetAudioMode)
        executeRequired(AppBootstrapStep.INIT_API_CONFIG, initApiConfig)
        executeBestEffort(AppBootstrapStep.LOAD_PLUGINS, loadPlugins)
        executeRequired(AppBootstrapStep.REFRESH_SERVER_IDENTITY, refreshServerIdentity)
        executeRequired(AppBootstrapStep.INIT_TOKEN_MANAGER, initTokenManager)
        executeRequired(AppBootstrapStep.INSTALL_WEB_SOCKET_CLIENT, installWebSocketClient)
        executeRequired(AppBootstrapStep.START_WEB_SOCKET_EVENT_BRIDGE, startWebSocketEventBridge)
        executeRequired(AppBootstrapStep.SCHEDULE_PUSH_REGISTRATION, schedulePushRegistration)
        executeBestEffort(AppBootstrapStep.RESTORE_LAUNCHER_COMPONENT, restoreLauncherComponent)
        executeRequired(AppBootstrapStep.MARK_APPLICATION_INIT, markApplicationInit)
        executeRequired(AppBootstrapStep.REBUILD_IMAGE_LOADER, rebuildImageLoader)
        executeRequired(AppBootstrapStep.ENSURE_NOTIFICATION_CHANNELS, ensureNotificationChannels)
        executeRequired(AppBootstrapStep.ENSURE_PUSH_KEEP_ALIVE, ensurePushKeepAlive)
        executeRequired(AppBootstrapStep.REGISTER_PHONE_ACCOUNT, registerPhoneAccount)
        executeRequired(AppBootstrapStep.START_TYPING_PRESENCE, startTypingPresence)
    }

    private fun executeRequired(step: AppBootstrapStep, action: () -> Unit) {
        onStep(step)
        action()
    }

    private fun executeBestEffort(step: AppBootstrapStep, action: () -> Unit) {
        onStep(step)
        try {
            action()
        } catch (error: Throwable) {
            onFailure(step, error)
        }
    }
}

internal fun runMainProcessBootstrap(
    app: MaodouchatApp,
    accountSession: AccountSessionComponent,
) {
    AppBootstrapCoordinator(
        resetAudioMode = { resetStaleCallAudioMode(app) },
        initApiConfig = { ApiConfig.init(app) },
        loadPlugins = { PluginRegistry.load(app) },
        refreshServerIdentity = { ServerIdentity.refreshAsync() },
        initTokenManager = { TokenManager.getInstance(app) },
        installWebSocketClient = { WebSocketClient.install(accountSession.realtimeConnectionManager) },
        startWebSocketEventBridge = {
            app.webSocketEventBridge.start(WebSocketClient.events, app.applicationScope)
        },
        schedulePushRegistration = {
            app.applicationScope.launch { PushRegistrationManager.initialize(app) }
        },
        restoreLauncherComponent = { restoreLauncherComponent(app) },
        markApplicationInit = { StartupTracer.mark("applicationInit") },
        rebuildImageLoader = { app.rebuildImageLoader() },
        ensureNotificationChannels = { NotificationInfrastructure.ensureChannels(app) },
        ensurePushKeepAlive = { PushKeepAlive.ensureForUser(app) },
        registerPhoneAccount = { CallSystemIntegration(app).registerPhoneAccount() },
        startTypingPresence = {
            TypingPresenceStore.start(
                app.realtimeEventDispatcher,
                currentUserId = { TokenManager.getInstanceOrNull()?.getUserId().orEmpty() },
            )
        },
        onFailure = { step, error ->
            Log.w(TAG, "bootstrap step=$step failed", error)
        },
    ).run()
}

private fun resetStaleCallAudioMode(context: Context) {
    val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    if (audioManager.mode == AudioManager.MODE_IN_COMMUNICATION) {
        audioManager.mode = AudioManager.MODE_NORMAL
    }
}

private fun restoreLauncherComponent(context: Context) {
    val userId = TokenManager.getInstance(context).getUserId().orEmpty()
    if (userId.isNotBlank()) {
        FakeChatManager.restoreLauncherIfHiddenForUser(context, userId)
    }
    val component = ComponentName(context, MainActivity::class.java)
    context.packageManager.setComponentEnabledSetting(
        component,
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
        PackageManager.DONT_KILL_APP,
    )
}

private const val TAG = "MaodouchatApp"
