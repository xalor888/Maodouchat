package com.maodouchat.di

import com.maodouchat.MaodouchatApp
import com.maodouchat.ai.ImageOcrAutoIndexer
import com.maodouchat.core.realtime.AccountScopedRealtimeConnectionManager
import com.maodouchat.core.realtime.RealtimeEventDispatcher
import com.maodouchat.core.session.SessionContext
import com.maodouchat.core.session.SessionContextProvider
import com.maodouchat.crypto.SenderKeyRetryManager
import com.maodouchat.crypto.SignalProtocol
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.messaging.v2.MessagingV2Outbox
import com.maodouchat.messaging.v2.MessagingV2Runtime
import com.maodouchat.network.ApiConfig
import com.maodouchat.network.TokenManager
import com.maodouchat.network.WebSocketTransport
import com.maodouchat.security.DefaultSecretConversationController
import com.maodouchat.security.SecureSessionManager
import kotlinx.coroutines.CoroutineScope

/**
 * Process-local session epoch for deep-links / buffered navigation.
 * Bumped on logout so pending notification targets and open-missed events
 * from the previous account cannot fire after the next login.
 */
internal class SessionGenerationCounter {
    @Volatile
    private var sessionGeneration: Long = 0L

    fun current(): Long = sessionGeneration

    fun invalidate() {
        sessionGeneration += 1L
    }
}

/**
 * 账号作用域依赖组件：收敛与当前登录账号/本地加密存储生命周期绑定的组件。
 *
 * 包含实时连接管理器、本地加密库、Signal 协议栈、会话清理管理器、SenderKey 重试器、
 * 自动图片 OCR 索引器、MessagingV2Runtime、私密会话控制器，以及对应的会话世代计数。
 *
 * 所有存储/运行时引用均为 `@Volatile` 可空字段 + 双检锁按需创建，确保：
 * 1. 不阻塞首帧渲染；
 * 2. 删库/换号重建时 `rebuildLocalStorageLifecycle()` 与 `SessionPurgeTeardown`
 *    仍可按固定顺序停止并清空旧引用，下次访问自动重建。
 *
 * `sessionContextProvider` 通过 provider 延迟获取，避免在 `Application` 构造期过早读取 `TokenManager`。
 */
internal class AccountSessionComponent(
    private val app: MaodouchatApp,
    private val sessionContextProviderFactory: () -> SessionContextProvider,
    private val scope: CoroutineScope,
    private val realtimeEventDispatcher: RealtimeEventDispatcher,
    private val sessionGeneration: SessionGenerationCounter,
    private val tokenManagerProvider: () -> TokenManager,
    private val onEncryptedDatabaseDestroyed: () -> Unit,
) {
    private val sessionContextProvider: SessionContextProvider by lazy {
        sessionContextProviderFactory()
    }

    @Volatile internal var _database: AppDatabase? = null
    @Volatile internal var _signalProtocol: SignalProtocol? = null
    @Volatile internal var _secureSessionManager: SecureSessionManager? = null
    @Volatile internal var _senderKeyRetryManager: SenderKeyRetryManager? = null
    @Volatile internal var _imageOcrAutoIndexer: ImageOcrAutoIndexer? = null
    @Volatile internal var _messagingV2Runtime: MessagingV2Runtime? = null
    @Volatile internal var _secretConversationController: DefaultSecretConversationController? = null

    val realtimeConnectionManager: AccountScopedRealtimeConnectionManager by lazy {
        AccountScopedRealtimeConnectionManager(
            sessionContextProvider = sessionContextProvider,
            transport = WebSocketTransport,
            scope = scope,
        )
    }

    fun currentSessionGeneration(): Long = sessionGeneration.current()

    fun invalidateSessionGeneration() {
        sessionGeneration.invalidate()
    }

    fun ensureRealtimeConnected() {
        val tokenManager = tokenManagerProvider()
        val token = tokenManager.getToken()
        val userId = tokenManager.getUserId()
        if (!token.isNullOrBlank() && !userId.isNullOrBlank()) {
            realtimeConnectionManager.start(
                serverUrl = ApiConfig.WS_URL,
                accessToken = token,
                owner = SessionContext(
                    ownerUserId = userId,
                    generation = currentSessionGeneration(),
                ),
                reconnect = true,
            )
        }
    }

    fun disconnectRealtime() {
        realtimeConnectionManager.stopCurrent()
    }

    // 延迟初始化 + 双检锁：后台线程首次访问时创建，不阻塞 onCreate
    val database: AppDatabase
        get() = _database ?: synchronized(this) {
            _database ?: AppDatabase.getInstance(app).also { _database = it }
        }

    val signalProtocol: SignalProtocol
        get() = _signalProtocol ?: synchronized(this) {
            _signalProtocol ?: SignalProtocol(database.signalKeyDao(), database.identityTrustDao())
                .also { _signalProtocol = it }
        }

    val secureSessionManager: SecureSessionManager
        get() = _secureSessionManager ?: synchronized(this) {
            _secureSessionManager ?: SecureSessionManager(
                context = app,
                database = database,
                signalProtocol = signalProtocol,
                tokenManager = tokenManagerProvider(),
                realtimeConnectionManager = realtimeConnectionManager,
                onEncryptedDatabaseDestroyed = onEncryptedDatabaseDestroyed,
            ).also { _secureSessionManager = it }
        }

    val senderKeyRetryManager: SenderKeyRetryManager
        get() = _senderKeyRetryManager ?: synchronized(this) {
            _senderKeyRetryManager ?: SenderKeyRetryManager(
                retryDao = database.senderKeyRetryDao(),
                signalProtocol = signalProtocol,
                tokenManager = tokenManagerProvider(),
                context = app,
            ).also { _senderKeyRetryManager = it }
        }

    val imageOcrAutoIndexer: ImageOcrAutoIndexer
        get() = _imageOcrAutoIndexer ?: synchronized(this) {
            _imageOcrAutoIndexer ?: ImageOcrAutoIndexer(
                context = app,
                database = database,
            ).also { _imageOcrAutoIndexer = it }
        }

    val messagingV2Runtime: MessagingV2Runtime
        get() = _messagingV2Runtime ?: synchronized(this) {
            _messagingV2Runtime ?: MessagingV2Runtime(
                app = app,
                scope = scope,
                realtimeDispatcher = realtimeEventDispatcher,
            ).also {
                _messagingV2Runtime = it
            }
        }

    val messagingV2Outbox: MessagingV2Outbox
        get() = messagingV2Runtime.outboxWriter

    /** 登录成功/删库重建后的统一钩子，V2 收发与 sender-key 重试都必须重新在跑。 */
    fun ensureMessagingRuntimeStarted() {
        messagingV2Runtime.start()
        senderKeyRetryManager.start(scope)
    }

    val secretConversationController: DefaultSecretConversationController
        get() = _secretConversationController ?: synchronized(this) {
            _secretConversationController ?: DefaultSecretConversationController(
                context = app,
                database = database,
                scope = scope,
            ).also {
                _secretConversationController = it
            }
        }
}
