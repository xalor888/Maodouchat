package com.maodouchat.crypto

import com.maodouchat.core.crypto.DecryptRetryTracker
import com.maodouchat.core.crypto.SignalInitializationPolicy
import com.maodouchat.core.crypto.SignalProtocolConstants
import com.maodouchat.core.crypto.SignalStorePersistenceException
import com.maodouchat.domain.conversation.LikeQueryPolicy
import com.maodouchat.core.model.SignalInitializationState
import com.maodouchat.data.local.dao.IdentityTrustDao
import com.maodouchat.data.local.dao.SignalKeyDao
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.fingerprint.NumericFingerprintGenerator
import org.signal.libsignal.protocol.state.PreKeyRecord
import org.signal.libsignal.protocol.state.SignalProtocolStore
import org.signal.libsignal.protocol.state.SignedPreKeyRecord
import org.signal.libsignal.protocol.util.KeyHelper
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock

internal class SessionSetupLock(val mutex: Mutex = Mutex(), var users: Int = 0)

/**
 * Signal 协议共享上下文与并发状态（M03 解耦）。
 * 集中管理密钥对、存储引用、并发互斥锁与初始化标志。
 */
internal class SignalProtocolContext(
    val signalKeyDao: SignalKeyDao,
    val identityTrustDao: IdentityTrustDao
) {
    val initializationMutex = Mutex()
    val cryptoLock = ReentrantLock()
    val numericFingerprintGenerator = NumericFingerprintGenerator(5200)
    val sessionSetupLocks = ConcurrentHashMap<String, SessionSetupLock>()
    val sessionsRequiringReestablishment = ConcurrentHashMap.newKeySet<String>()
    val decryptRetryTracker = DecryptRetryTracker()

    lateinit var protocolStore: SignalProtocolStore

    @Volatile var currentUserId: String? = null
    @Volatile var initializationSucceeded: Boolean = false

    /**
     * G39 诊断：`initialize` 过去把异常吞掉只回一个布尔，导致 E2E 夹具只能报
     * 「bootstrap 失败」而没有任何因果信息。这里把**最后一次**初始化失败的原因记下来，
     * 供诊断（生产上也能用来排障，不再只依赖 logcat）。
     */
    @Volatile var lastInitializationFailure: Throwable? = null
    @Volatile var localCryptoReady: Boolean = false
    @Volatile var identityRestoredFromStore: Boolean = false
    @Volatile var deviceIdMigrationOccurred: Boolean = false
    @Volatile var devicePendingApproval: Boolean = false

    /**
     * D10：本机处于「PENDING 且无其它 CONFIRMED 设备」的死锁。置位后 UI 必须提供
     * 显式身份重置入口，否则用户永远无法收发加密消息。
     */
    private val deviceResetRequiredState = MutableStateFlow(false)
    val deviceResetRequired: StateFlow<Boolean> = deviceResetRequiredState.asStateFlow()

    fun markDeviceResetRequired(required: Boolean) {
        deviceResetRequiredState.value = required
    }

    var registrationId: Int = 0
    lateinit var identityKeyPair: IdentityKeyPair
    var signedPreKey: SignedPreKeyRecord? = null
    var preKeys: List<PreKeyRecord> = emptyList()
    @Volatile var preKeyPublicationPending: Boolean = false
    @Volatile var signedPreKeyPublicationPending: Boolean = false
    var localDeviceId: Int = SignalProtocolConstants.DEFAULT_DEVICE_ID

    fun isSignalStoreHealthy(): Boolean =
        (protocolStore as? PersistentSignalProtocolStore)?.persistenceFailure() == null

    fun throwIfSignalStorePersistenceFailed() {
        val failure = (protocolStore as? PersistentSignalProtocolStore)?.persistenceFailure() ?: return
        throw SignalStorePersistenceException(failure)
    }

    fun scopedKey(keyType: String): String {
        return currentUserId?.let {
            "user:${LikeQueryPolicy.escapeForPrefix(it)}:$keyType"
        } ?: "anonymous:$keyType"
    }

    fun initializationState(): SignalInitializationState {
        val storeHealthy = isSignalStoreHealthy()
        return SignalInitializationState(
            accountId = currentUserId,
            localCryptoReady = localCryptoReady && storeHealthy,
            publicationReady = initializationSucceeded && storeHealthy,
        )
    }

    fun applyInitializationState(state: SignalInitializationState) {
        currentUserId = state.accountId
        localCryptoReady = state.localCryptoReady
        initializationSucceeded = state.publicationReady
    }

    fun generateIdentityKeys() {
        registrationId = KeyHelper.generateRegistrationId(false)
        identityKeyPair = IdentityKeyPair.generate()
        protocolStore = PersistentSignalProtocolStore(
            signalKeyDao = signalKeyDao,
            identityTrustDao = identityTrustDao,
            accountId = currentUserId ?: SignalProtocolConstants.ANONYMOUS_ACCOUNT_ID,
            identityKeyPair = identityKeyPair,
            registrationId = registrationId
        )
    }

    fun restoreIdentityKeys(regId: Int, keyPair: IdentityKeyPair) {
        registrationId = regId
        identityKeyPair = keyPair
        protocolStore = PersistentSignalProtocolStore(
            signalKeyDao = signalKeyDao,
            identityTrustDao = identityTrustDao,
            accountId = currentUserId ?: SignalProtocolConstants.ANONYMOUS_ACCOUNT_ID,
            identityKeyPair = identityKeyPair,
            registrationId = registrationId
        )
    }

    fun isLocalStoreReadyFor(userId: String): Boolean =
        isSignalStoreHealthy() &&
            SignalInitializationPolicy.canUseLocalCrypto(currentUserId, localCryptoReady, userId)

    fun isLocalCryptoReadyFor(userId: String): Boolean =
        !devicePendingApproval && isLocalStoreReadyFor(userId)

    fun isInitializedFor(userId: String): Boolean =
        userId.isNotBlank() && initializationSucceeded && currentUserId == userId && isSignalStoreHealthy()

    init {
        generateIdentityKeys()
    }
}
