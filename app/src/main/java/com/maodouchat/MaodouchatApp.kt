package com.maodouchat

import android.app.Application
import android.content.Context
import com.maodouchat.bootstrap.AppImageLoaderFactory
import com.maodouchat.bootstrap.runMainProcessBootstrap
import com.maodouchat.bootstrap.startAppBackgroundMaintenance
import com.maodouchat.core.model.IncomingCallWake
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.NotificationCenterItem
import com.maodouchat.core.model.OpenContactsRequest
import com.maodouchat.core.model.OpenMissedCallsRequest
import com.maodouchat.core.realtime.WebSocketEventBridge
import com.maodouchat.crypto.SenderKeyRetryManager
import com.maodouchat.crypto.SignalProtocol
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.repository.NotificationCenterRepository
import com.maodouchat.di.AccountSessionComponent
import com.maodouchat.di.AppGraph
import com.maodouchat.di.SessionGenerationCounter
import com.maodouchat.messaging.v2.MessagingV2Runtime
import com.maodouchat.network.ApiConfig
import com.maodouchat.network.TokenManager
import com.maodouchat.security.SecureSessionManager
import com.maodouchat.session.TokenManagerSessionContextProvider
import com.maodouchat.util.AppLocaleManager

/**
 * Application 类 — 全局初始化与薄壳委托入口。
 *
 * 依赖图已拆分为两层：
 * - [AppGraph]（进程级、无 Context/账号依赖）：`applicationScope`、实时事件分发/桥接、
 *   V2 变更总线、群成员内存快照及跨 ViewModel 事件流；
 * - [AccountSessionComponent]（账号/加密存储作用域）：实时连接管理器、Room/SQLCipher、
 *   Signal 协议栈、`SecureSessionManager`、`SenderKeyRetryManager`、OCR 索引器、
 *   `MessagingV2Runtime`、私密会话控制器及会话世代计数。
 *
 * 同步启动编排、后台维护循环与 `ImageLoader` 构建已下沉至 `com.maodouchat.bootstrap`。
 * 本类仅保留 Android Application 生命周期、本地存储重建编排入口，
 * 以及强绑定 `MaodouchatApp` Context / 重建清空链的 `sendFacadeCache`、`repositoryCache`、
 * `conversationReadReceiptCoordinator`；全部既有公开与 internal 成员签名保持逐字不变。
 */
class MaodouchatApp : Application() {

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLocaleManager.wrap(base))
        // 冷启动计时（B7 启动预算：首帧 <1.2s / 可交互 <1.8s），配合 systrace/perfetto
        com.maodouchat.perf.StartupTracer.beginColdStart()
    }

    private val accountSession: AccountSessionComponent by lazy {
        AccountSessionComponent(
            app = this,
            sessionContextProviderFactory = {
                TokenManagerSessionContextProvider(TokenManager.getInstance(this))
            },
            scope = applicationScope,
            realtimeEventDispatcher = realtimeEventDispatcher,
            sessionGeneration = sessionGenerationCounter,
            tokenManagerProvider = { TokenManager.getInstance(this) },
            onEncryptedDatabaseDestroyed = { rebuildLocalStorage() },
        )
    }

    internal var _database: AppDatabase?
        get() = accountSession._database
        set(value) {
            accountSession._database = value
        }

    internal var _signalProtocol: SignalProtocol?
        get() = accountSession._signalProtocol
        set(value) {
            accountSession._signalProtocol = value
        }

    internal var _secureSessionManager: SecureSessionManager?
        get() = accountSession._secureSessionManager
        set(value) {
            accountSession._secureSessionManager = value
        }

    internal var _senderKeyRetryManager: SenderKeyRetryManager?
        get() = accountSession._senderKeyRetryManager
        set(value) {
            accountSession._senderKeyRetryManager = value
        }

    internal var _imageOcrAutoIndexer: com.maodouchat.ai.ImageOcrAutoIndexer?
        get() = accountSession._imageOcrAutoIndexer
        set(value) {
            accountSession._imageOcrAutoIndexer = value
        }

    internal var _messagingV2Runtime: MessagingV2Runtime?
        get() = accountSession._messagingV2Runtime
        set(value) {
            accountSession._messagingV2Runtime = value
        }

    internal var _secretConversationController: com.maodouchat.security.DefaultSecretConversationController?
        get() = accountSession._secretConversationController
        set(value) {
            accountSession._secretConversationController = value
        }

    val realtimeEventDispatcher: com.maodouchat.core.realtime.RealtimeEventDispatcher
        get() = appGraph.realtimeEventDispatcher

    val webSocketEventBridge: WebSocketEventBridge
        get() = appGraph.webSocketEventBridge

    fun ensureRealtimeConnected() {
        accountSession.ensureRealtimeConnected()
    }

    fun disconnectRealtime() {
        accountSession.disconnectRealtime()
    }

    // 延迟初始化 + 双检锁：后台线程首次访问时创建，不阻塞 onCreate
    val database: AppDatabase
        get() = accountSession.database

    val signalProtocol: SignalProtocol
        get() = accountSession.signalProtocol

    val secureSessionManager: SecureSessionManager
        get() = accountSession.secureSessionManager

    val senderKeyRetryManager: SenderKeyRetryManager
        get() = accountSession.senderKeyRetryManager

    val imageOcrAutoIndexer: com.maodouchat.ai.ImageOcrAutoIndexer
        get() = accountSession.imageOcrAutoIndexer

    val messagingV2Runtime: MessagingV2Runtime
        get() = accountSession.messagingV2Runtime

    val messagingV2Outbox: com.maodouchat.messaging.v2.MessagingV2Outbox
        get() = accountSession.messagingV2Outbox

    /** 登录成功/删库重建后的统一钩子，V2 收发与 sender-key 重试都必须重新在跑。 */
    fun ensureMessagingRuntimeStarted() {
        accountSession.ensureMessagingRuntimeStarted()
    }

    val secretConversationController: com.maodouchat.security.DefaultSecretConversationController
        get() = accountSession.secretConversationController

    // 发送门面只保留一个 App 作用域实例：主聊天、Agent、快捷回复共用同一份
    // 持久化幂等台账；删库重建时由 sendFacadeCache.clear() 丢弃旧库引用。
    // 留在 MaodouchatApp 原因：AppSendFacadeCache 直接持有 MaodouchatApp 实例并跨
    // AppGraph / AccountSessionComponent 组合数据库、outbox 与私密会话控制器。
    internal val sendFacadeCache by lazy {
        com.maodouchat.AppSendFacadeCache(
            app = this,
            databaseProvider = { database },
            outboxProvider = { messagingV2Outbox },
            secretConversationController = { secretConversationController },
            currentUserId = { TokenManager.getInstance(this).getUserId().orEmpty() },
        )
    }

    val conversationCommandFacade: com.maodouchat.domain.messaging.DefaultConversationCommandFacade
        get() =
            sendFacadeCache.conversationCommandFacade

    val quickReplyUseCase: com.maodouchat.domain.messaging.QuickReplyUseCase
        get() =
            sendFacadeCache.quickReplyUseCase

    // 留在 MaodouchatApp 原因：每次访问按当前 Context/database/outbox/chatRepository 现装，
    // 横跨账户作用域存储与应用级仓库缓存。
    val conversationReadReceiptCoordinator: com.maodouchat.conversation.ConversationReadReceiptCoordinator
        get() = com.maodouchat.conversation.DefaultConversationReadReceiptCoordinator(
            context = this,
            database = database,
            outbox = messagingV2Outbox,
            secretConversationController = secretConversationController,
            tokenManager = TokenManager.getInstance(this),
            chatRepository = chatRepository,
        )

    internal val messagingV2MutationEvents
        get() = appGraph.messagingV2MutationEvents

    internal val chatTopicSendEvents
        get() = appGraph.chatTopicSendEvents

    /** 通知中心聚合仓库：统一持久化所有的应用层通知事件 */
    val notificationCenter: NotificationCenterRepository get() = repositoryCache.notificationCenter

    /** 群成员状态与快照存储（U06） */
    val groupMembershipStore: com.maodouchat.domain.groups.GroupMembershipStore
        get() = appGraph.groupMembershipStore

    val userRepository: com.maodouchat.data.repository.UserRepository get() = repositoryCache.user

    val chatRepository: com.maodouchat.data.repository.ChatRepository get() = repositoryCache.chat

    // 全局应用作用域 — 用 SupervisorJob + CoroutineExceptionHandler 避免未捕获异常直接崩溃
    val applicationScope get() = appGraph.applicationScope

    // 留在 MaodouchatApp 原因：AppRepositoryCache 直接持有 MaodouchatApp 引用并由
    // rebuildLocalStorageLifecycle() 显式清空，避免把 Context 泄漏到无状态 AppGraph。
    internal val repositoryCache by lazy {
        AppRepositoryCache(this, { database }, applicationScope)
    }

    override fun onCreate() {
        super.onCreate()
        val processName = currentProcessName()
        if (!shouldRunAppBootstrap(processName, packageName)) {
            android.util.Log.i("MaodouchatApp", "skip bootstrap in $processName")
            return
        }
        instance = this
        runMainProcessBootstrap(app = this, accountSession = accountSession)
        startAppBackgroundMaintenance(app = this)
    }

    /**
     * 重建本地存储：SQLCipher 密码变更或数据库损坏时调用。
     * 关闭旧库 → 清空引用 → 下次访问时 lazy 重建。
     */
    internal fun clearCoilImageCaches() {
        AppImageLoaderFactory.clearCaches(this)
    }

    @Synchronized
    /**
     * 切换服务器后重建 Coil ImageLoader，apiHost/DNS/授权头拦截器
     * 按启动时的旧服务器构建，切换后 `/api/files/` 图片不再带 token（401）、
     * 且 PublicNetworkDns 对新主机（局域网 IP）硬阻断。setServer 成功后调用。
     */
    fun rebuildImageLoader() {
        val imageLoader = AppImageLoaderFactory.build(
            context = this,
            apiBaseUrlProvider = { ApiConfig.BASE_URL },
            tokenProvider = { TokenManager.getInstance(this).getToken() },
        )
        coil.Coil.setImageLoader(imageLoader)
    }

    @Synchronized
    fun rebuildLocalStorage() {
        rebuildLocalStorageLifecycle()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        AppImageLoaderFactory.clearMemoryCache(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            AppImageLoaderFactory.clearMemoryCache(this)
        }
    }

    companion object {
        lateinit var instance: MaodouchatApp
            private set

        private val sessionGenerationCounter = SessionGenerationCounter()
        private val appGraph = AppGraph(
            sessionGenerationProvider = sessionGenerationCounter::current,
        )

        val chatReadEvents = appGraph.chatReadEvents
        fun emitChatRead(chatId: String) {
            appGraph.emitChatRead(chatId)
        }

        val chatMessageSentEvents = appGraph.chatMessageSentEvents
        fun emitMessageSent(
            chatId: String,
            previewText: String,
            messageTypeWire: String = "TEXT",
            playSendSound: Boolean = true,
        ) {
            appGraph.emitMessageSent(
                chatId = chatId,
                previewText = previewText,
                messageTypeWire = messageTypeWire,
                playSendSound = playSendSound,
            )
        }

        /** After local delete/revoke (or head edit), list recomputes lastMessage from Room. */
        fun emitChatListPreviewRefresh(chatId: String) {
            appGraph.emitChatListPreviewRefresh(chatId)
        }

        val attachmentFinalizedEvents = appGraph.attachmentFinalizedEvents
        fun emitAttachmentFinalized(message: Message) {
            appGraph.emitAttachmentFinalized(message)
        }

        /**
         * 当前正在查看的聊天 ID（用于跨 ViewModel 同步）。
         * ChatDetailViewModel 初始化时设置，onCleared 时清除。
         * ChatListViewModel 据此跳过活跃聊天的未读数递增，避免竞态。
         */
        @Volatile
        var activeChatId: String? = null

        /**
         * ChatDetail VM 仍活着的会话。Activity onStop 会清 [activeChatId] 以便后台弹托盘，
         * 但不得让列表对同一条 1:1 密文再解一次（双 ratchet → 永久无法解密）。
         */
        @Volatile
        var openChatDetailId: String? = null

        /** Process is visible (MainActivity STARTED). Foreground messages must not play tray/in-app receive tones. */
        @Volatile
        var appInForeground: Boolean = false

        /** When the current chat surface became active. Used so backlog ingest does not play a receive tone. */
        @Volatile
        var activeChatOpenedAtMs: Long = 0L

        fun currentSessionGeneration(): Long = sessionGenerationCounter.current()

        fun invalidateSessionGeneration() {
            sessionGenerationCounter.invalidate()
        }

        /** 推送/通知中心统一入口：保存"通知中心聚合"条目。 */
        fun emitNotificationCenterItem(item: NotificationCenterItem, expectedUserId: String? = null) {
            instance.notificationCenter.add(item, expectedUserId)
        }

        val incomingCallWakeEvents = appGraph.incomingCallWakeEvents
        fun emitIncomingCallWake(wake: IncomingCallWake = IncomingCallWake()) {
            appGraph.emitIncomingCallWake(wake)
        }
        fun consumeIncomingCallWake(wake: IncomingCallWake) {
            appGraph.consumeIncomingCallWake(wake)
        }

        val openMissedCallsEvents = appGraph.openMissedCallsEvents
        fun emitOpenMissedCalls(atMillis: Long = System.currentTimeMillis()) {
            appGraph.emitOpenMissedCalls(atMillis)
        }
        fun consumeOpenMissedCalls(request: OpenMissedCallsRequest) {
            appGraph.consumeOpenMissedCalls(request)
        }

        val openContactsEvents = appGraph.openContactsEvents
        fun emitOpenContacts(atMillis: Long = System.currentTimeMillis()) {
            appGraph.emitOpenContacts(atMillis)
        }
        fun consumeOpenContacts(request: OpenContactsRequest) {
            appGraph.consumeOpenContacts(request)
        }
    }
}
