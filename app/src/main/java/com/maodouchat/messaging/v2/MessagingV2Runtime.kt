package com.maodouchat.messaging.v2

import android.util.Log
import com.maodouchat.MaodouchatApp
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.realtime.RealtimeConnectionState
import com.maodouchat.core.realtime.RealtimeDomainEvent
import com.maodouchat.core.realtime.SyncCoordinator
import com.maodouchat.data.repository.ChannelPublisherSettingsSyncRuntime
import com.maodouchat.data.repository.LocalMessageStore
import com.maodouchat.domain.conversation.ChatTopicSendEvent
import com.maodouchat.domain.groups.ChannelPublisherSyncPolicy
import com.maodouchat.domain.messaging.OutboxKind
import com.maodouchat.domain.messaging.SenderKeyRetrySessionPolicy
import com.maodouchat.domain.messaging.outboxTopicId
import com.maodouchat.network.ApiService
import com.maodouchat.network.TokenManager
import com.maodouchat.network.WebSocketClient
import com.maodouchat.network.api.SyncApiClient
import com.maodouchat.core.model.WebSocketEvent
import com.maodouchat.security.SecureSessionManager
import com.maodouchat.sync.AppSyncEventListener
import com.maodouchat.sync.ChannelCommentEventBus
import com.maodouchat.sync.SharedPrefsSyncCursorStore
import com.maodouchat.watermark.InboundWatermarkBadgeResolver
import com.maodouchat.watermark.WatermarkKeyStore
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import com.maodouchat.domain.messaging.InboxSyncLimits
import com.maodouchat.domain.messaging.OutboxState
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Process-scoped lifecycle owner for durable v2 transport convergence.
 *
 * 它是 `domain:messaging` 里 [com.maodouchat.domain.messaging.MessagingV2Runtime] 端口的生产实现
 * （同名不同角色，不是重复实现）：domain 侧只有接口与 `OutboxState`，装配与生命周期在这里。
 */
class MessagingV2Runtime(
    private val app: MaodouchatApp,
    private val scope: CoroutineScope,
    private val realtimeDispatcher: com.maodouchat.core.realtime.RealtimeEventDispatcher? = null,
) : com.maodouchat.domain.messaging.MessagingV2Runtime {
    private val tokenManager = TokenManager.getInstance(app)
    private val messageStore = LocalMessageStore(app.database.messageDao(), app.database)
    private val dao = app.database.messagingV2Dao()
    /** domain 端口 `outbox` 状态流。 */
    override val outbox = sessionScopedFlow(
        contexts = tokenManager.sessionContexts,
        emptyValue = OutboxState(pendingCount = 0, retryingCount = 0),
    ) { ownerUserId ->
        combine(
            dao.observePendingOutboxCount(ownerUserId),
            dao.observeRetryingOutboxCount(ownerUserId),
        ) { pending, retrying -> OutboxState(pendingCount = pending, retryingCount = retrying) }
    }
    val outboxWriter = MessagingV2Outbox(
        database = app.database,
        dao = app.database.messagingV2Dao(),
        ownerUserId = { tokenManager.getUserId().orEmpty() },
        deviceId = app.signalProtocol::getDeviceId,
        wakeTransport = ::wakeTransport,
    )
    private val notifier by lazy {
        MessagingV2ArrivalNotifier(
            app = app,
            ownerUserId = { tokenManager.getUserId().orEmpty() },
        )
    }
    private val watermarkKeyStore by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        WatermarkKeyStore.create(app)
    }
    private val timelineProjector by lazy {
        MessagingV2TimelineProjector(
            app = app,
            messageStore = messageStore,
            ownerUserId = { tokenManager.getUserId().orEmpty() },
            notifier = notifier,
            sendDeliveryReceipt = outboxWriter::enqueueDeliveryReceipt,
            onAuthoritativeMutation = app.messagingV2MutationEvents::publish,
            onSenderKeyRequest = { conversationId, epoch, requesterUserId ->
                app.senderKeyRetryManager.enqueue(
                    conversationId,
                    epoch,
                    "v2_peer_request:${requesterUserId.take(40)}",
                    delayMs = 0L,
                )
                runCatching {
                    app.senderKeyRetryManager.ensureCoverageNow(conversationId, epoch).getOrThrow()
                }
            },
            onPeerWatermarkKey = { kid, key ->
                if (watermarkKeyStore.putPeerKey(kid, key)) {
                    InboundWatermarkBadgeResolver.notifyPeerKeyStored()
                }
            },
        )
    }
    private val groupMessagingCoordinator by lazy {
        createAndroidGroupMessagingCoordinator(app, app.signalProtocol, tokenManager)
    }
    private val inboxSynchronizer by lazy {
        MessagingV2InboxSynchronizer(
            dao = app.database.messagingV2Dao(),
            processor = SignalMessagingV2EnvelopeProcessor(
                signalProtocol = app.signalProtocol,
                inboxDao = app.database.messagingV2Dao(),
                domainSink = timelineProjector::project,
                groupRevisionProvider = { chatId ->
                    app.database.chatDao().getChatById(chatId)?.memberRevision
                },
                onSenderKeyMissing = { envelope, epoch ->
                    outboxWriter.enqueueSenderKeyRequest(
                        conversationId = envelope.conversationId,
                        requestedSenderUserId = envelope.senderUserId,
                        groupRevision = epoch,
                        failedMessageId = envelope.messageId,
                    )
                },
                onFutureGroupEpoch = { envelope, _ ->
                    refreshGroupRevisionForFutureEpoch(envelope.conversationId)
                },
                onContentRejected = { envelope, reason ->
                    Log.w(
                        TAG,
                        "v2 content rejected kind=${envelope.kind} messageId=${envelope.messageId} reason=$reason",
                    )
                },
                onContentDegraded = { envelope, reason ->
                    Log.i(
                        TAG,
                        "v2 content degraded kind=${envelope.kind} messageId=${envelope.messageId} reason=$reason",
                    )
                },
            ),
        )
    }
    private val snapshotCache = MessagingV2ConversationSnapshotCache()
    private val envelopePreparer by lazy {
        SignalMessagingV2EnvelopePreparer(
            signalProtocol = app.signalProtocol,
            snapshotProvider = CachingMessagingV2ConversationSnapshotProvider(
                delegate = ApiMessagingV2ConversationSnapshotProvider {
                    tokenManager.getUserId().orEmpty()
                },
                ownerUserId = { tokenManager.getUserId().orEmpty() },
                cache = snapshotCache,
            ),
            ensureGroupReady = { groupId, epoch ->
                app.senderKeyRetryManager.ensureCoverageNow(groupId, epoch).getOrThrow()
            },
        )
    }
    private val outboxCoordinator by lazy {
        MessagingV2OutboxCoordinator(
            dao = app.database.messagingV2Dao(),
            preparer = envelopePreparer,
            onCompleted = { message ->
                messageStore.updateMessageStatus(message.messageId, MessageStatus.SENT)
            },
            onTopicAssigned = { message, topicId, serverTimestamp ->
                app.chatTopicSendEvents.emit(
                    ChatTopicSendEvent.Assigned(
                        ownerUserId = message.ownerUserId,
                        chatId = message.conversationId,
                        messageId = message.messageId,
                        topicId = topicId,
                        updatedAtMs = serverTimestamp,
                    ),
                )
                realtimeDispatcher?.dispatch(
                    RealtimeDomainEvent.GroupTopicsChanged(message.conversationId),
                )
            },
            onTerminalFailure = { message, statusCode, serverCode ->
                if (message.kind == OutboxKind.DATA) {
                    outboxTopicId(message.localPayload)?.let { topicId ->
                        app.chatTopicSendEvents.emit(
                            ChatTopicSendEvent.Failed(
                                ownerUserId = message.ownerUserId,
                                chatId = message.conversationId,
                                messageId = message.messageId,
                                topicId = topicId,
                                statusCode = statusCode,
                                serverCode = serverCode,
                            ),
                        )
                    }
                }
            },
            terminalPort = MessagingV2OutboxTerminalStore(app.database),
            onSendInvalidation = { ownerUserId, conversationId, refreshPreKeys ->
                if (refreshPreKeys) {
                    envelopePreparer.requestForceRefresh(ownerUserId, conversationId)
                } else {
                    envelopePreparer.invalidateSnapshot(ownerUserId, conversationId)
                }
            },
        )
    }
    private var started = false
    private var lifecycleGeneration = 0L
    private var eventJob: Job? = null
    private var revisionEventJob: Job? = null
    private var connectionStateJob: Job? = null
    private var pollJob: Job? = null
    private val wakeJobs = mutableSetOf<Job>()
    private val syncMutex = Mutex()
    private val pendingSyncInboxWake = AtomicBoolean(false)
    private var syncCoordinatorOwner: String? = null
    private var syncCoordinator: SyncCoordinator? = null

    @Synchronized
    internal fun start() {
        if (started) return
        started = true
        val generation = ++lifecycleGeneration
        Log.i(TAG, "started generation=$generation")
        val dispatcher = realtimeDispatcher
        if (dispatcher != null) {
            eventJob = scope.launch {
                dispatcher.wakeEvents.collect { wake ->
                    if (!isActiveGeneration(generation)) return@collect
                    wake.serverPts?.let { pts ->
                        tokenManager.getUserId()?.takeIf(String::isNotBlank)?.let { owner ->
                            syncCoordinatorFor(owner).recordServerPtsHint(pts)
                        }
                    }
                    syncOnce(generation)
                }
            }
            revisionEventJob = scope.launch {
                dispatcher.groupRevisionEvents.collect { event ->
                    snapshotCache.invalidateConversation(event.chatId)
                }
            }
            connectionStateJob = scope.launch {
                dispatcher.connectionState.collect { state ->
                    if (state == RealtimeConnectionState.CONNECTED) {
                        snapshotCache.clear()
                    }
                }
            }
        } else {
            eventJob = scope.launch {
                WebSocketClient.events.collect { event ->
                    when (event) {
                        is WebSocketEvent.InboxAvailableV2 -> syncOnce(generation)
                        is WebSocketEvent.InboxAvailableV2WithPts -> {
                            if (isActiveGeneration(generation)) {
                                tokenManager.getUserId()?.takeIf(String::isNotBlank)?.let { owner ->
                                    syncCoordinatorFor(owner).recordServerPtsHint(event.pts)
                                }
                            }
                            syncOnce(generation)
                        }
                        is WebSocketEvent.GroupRevisionChanged ->
                            snapshotCache.invalidateConversation(event.chatId)
                        is WebSocketEvent.Connected ->
                            if (event.success) snapshotCache.clear()
                        else -> Unit
                    }
                }
            }
        }
        pollJob = scope.launch {
            while (isActive) {
                syncOnce(generation)
                delay(InboxSyncLimits.POLL_INTERVAL_MS)
            }
        }
    }

    /**
     * Cancels every job that captured the current database-backed collaborators and waits for any
     * in-flight convergence to leave [syncMutex]. A subsequent [start] binds fresh jobs only.
     */
    internal suspend fun stop() {
        val jobs = synchronized(this) {
            syncCoordinatorOwner = null
            syncCoordinator = null
            pendingSyncInboxWake.set(false)
            if (
                !started &&
                eventJob == null &&
                revisionEventJob == null &&
                connectionStateJob == null &&
                pollJob == null &&
                wakeJobs.isEmpty()
            ) {
                snapshotCache.clear()
                return
            }
            started = false
            lifecycleGeneration++
            buildList {
                eventJob?.let(::add)
                revisionEventJob?.let(::add)
                connectionStateJob?.let(::add)
                pollJob?.let(::add)
                addAll(wakeJobs)
            }.also {
                eventJob = null
                revisionEventJob = null
                connectionStateJob = null
                pollJob = null
                wakeJobs.clear()
            }
        }
        snapshotCache.clear()
        jobs.forEach(Job::cancel)
        jobs.joinAll()
        syncMutex.withLock { /* wait for a cancelled transport call that was already claimed */ }
    }

    /** 删库重建后的运行状态观测点（也供 instrumented 回归断言）。 */
    fun isStarted(): Boolean = synchronized(this) { started }

    internal suspend fun syncNow() {
        val generation = synchronized(this) { lifecycleGeneration.takeIf { started } }
        if (generation == null) {
            Log.w(TAG, "syncNow skipped: runtime not started")
            return
        }
        Log.d(TAG, "syncNow generation=$generation")
        syncOnce(generation)
    }

    /** domain 端口别名，对外暴露 `syncInbox`，与 [com.maodouchat.domain.messaging.MessagingV2Runtime] 契约一致。 */
    override suspend fun syncInbox() = syncNow()

    /** 幂等确认单个信封（标记 ACK-pending 后触发同步刷新），与 domain 端口一致。 */
    override suspend fun acknowledge(envelopeId: String) {
        if (envelopeId.isBlank()) return
        if (tokenManager.getUserId().isNullOrBlank()) return
        dao.markInboxAckPending(envelopeId, System.currentTimeMillis())
        syncNow()
    }

    /** 死信计数观测流（poison/dead-letter 排障观测入口）。 */
    val deadLetterCount = sessionScopedFlow(
        contexts = tokenManager.sessionContexts,
        emptyValue = 0,
        source = dao::observeDeadLetterCount,
    )

    /**
     * Pauses both receive and send convergence while destructive conversation state is removed.
     * This prevents an already-claimed envelope or outboxWriter row from projecting after cleanup.
     */
    internal suspend fun clearConversationState(
        ownerUserId: String,
        sessionGeneration: Long,
        conversationId: String,
        serverParticipantStateDeleted: Boolean,
    ) = syncMutex.withLock {
        if (
            tokenManager.getUserId() != ownerUserId ||
            MaodouchatApp.currentSessionGeneration() != sessionGeneration ||
            com.maodouchat.security.SecureSessionManager.isPurgeInProgress()
        ) {
            throw CancellationException("messaging_v2_cleanup_session_changed")
        }
        snapshotCache.invalidate(ownerUserId, conversationId)
        app.database.messagingV2Dao().clearConversationState(
            ownerUserId = ownerUserId,
            conversationId = conversationId,
            serverParticipantStateDeleted = serverParticipantStateDeleted,
            now = System.currentTimeMillis(),
        )
        if (!serverParticipantStateDeleted) wakeTransport()
    }

    private suspend fun syncOnce(generation: Long) = syncMutex.withLock {
        if (!isActiveGeneration(generation)) return@withLock
        val token = tokenManager.getToken()?.takeIf(String::isNotBlank) ?: return@withLock
        val owner = tokenManager.getUserId()?.takeIf(String::isNotBlank) ?: return@withLock
        if (!app.signalProtocol.isLocalCryptoReadyFor(owner)) return@withLock
        val deviceId = app.signalProtocol.getDeviceId()
        pendingSyncInboxWake.set(false)
        var userEventsSucceeded = false
        convergeTransportStages(
            syncInbox = { inboxSynchronizer.sync(token, owner, deviceId) },
            flushOutbox = { outboxCoordinator.flush(token, owner) },
            onDeferred = { stage, error ->
                Log.w(TAG, "v2 $stage convergence deferred: ${error.message}")
            },
            syncUserEvents = {
                if (deviceId > 0) {
                    syncCoordinatorFor(owner).syncOnce(token).getOrThrow()
                    userEventsSucceeded = true
                }
            },
        )
        val shouldWakeInbox = pendingSyncInboxWake.getAndSet(false)
        if (userEventsSucceeded && shouldWakeInbox && isActiveGeneration(generation)) {
            wakeTransport()
        }
    }

    @Synchronized
    private fun syncCoordinatorFor(ownerUserId: String): SyncCoordinator {
        val current = syncCoordinator
        if (current != null && syncCoordinatorOwner == ownerUserId) {
            return current
        }
        return SyncCoordinator(
            api = SyncApiClient,
            cursorStore = SharedPrefsSyncCursorStore(
                context = app,
                userId = ownerUserId,
            ),
            listener = AppSyncEventListener(
                onWakeInbox = { pendingSyncInboxWake.set(true) },
                onConversationEvent = { event ->
                    event.conversationId?.takeIf(String::isNotBlank)?.let { conversationId ->
                        snapshotCache.invalidate(ownerUserId, conversationId)
                    }
                },
                // 频道新评论：与 CONVERSATION 同样的轻量刷新（让频道会话的角标/预览能重算），
                // 并向评论面板发送提示（不解密、不写库——评论正文仍由频道评论 API 拉取）。
                onChannelCommentEvent = { event ->
                    event.conversationId?.takeIf(String::isNotBlank)?.let { conversationId ->
                        snapshotCache.invalidate(ownerUserId, conversationId)
                        ChannelCommentEventBus.publish(conversationId)
                    }
                },
                onChannelPublisherSettingsEvent = { event ->
                    event.conversationId?.takeIf(String::isNotBlank)?.let { conversationId ->
                        val eventVersion = ChannelPublisherSyncPolicy.parseEventVersion(event.payloadRef)
                        scope.launch {
                            ChannelPublisherSettingsSyncRuntime.get(app).syncChannel(
                                channelId = conversationId,
                                ownerUserId = ownerUserId,
                                eventVersion = eventVersion,
                            )
                        }
                    }
                },
            ),
        ).also {
            syncCoordinatorOwner = ownerUserId
            syncCoordinator = it
        }
    }

    private fun wakeTransport() {
        synchronized(this) {
            val generation = lifecycleGeneration.takeIf { started } ?: return
            lateinit var job: Job
            job = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    syncOnce(generation)
                } finally {
                    synchronized(this@MessagingV2Runtime) { wakeJobs.remove(job) }
                }
            }
            wakeJobs += job
            job.start()
        }
    }

    private suspend fun refreshGroupRevisionForFutureEpoch(conversationId: String): Long? {
        val owner = tokenManager.getUserId()?.takeIf(String::isNotBlank) ?: return null
        val token = tokenManager.getToken()?.takeIf(String::isNotBlank) ?: return null
        val snapshot = ApiService.getConversationSnapshotV2(token, conversationId)
            .onFailure { error ->
                if (error is CancellationException) throw error
                Log.w(TAG, "v2 future epoch snapshot refresh failed for $conversationId: ${error.message}")
            }
            .getOrNull() ?: return null
        if (!snapshot.isGroup || snapshot.memberRevision <= 0L) return null
        if (
            !SenderKeyRetrySessionPolicy.mayContinueBatch(
                owner,
                tokenManager.getToken().orEmpty(),
                tokenManager.getUserId(),
                SecureSessionManager.isPurgeInProgress(),
            )
        ) {
            return null
        }
        val advanced = app.database.chatDao().advanceMemberRevision(conversationId, snapshot.memberRevision) > 0
        if (advanced) {
            snapshotCache.invalidate(owner, conversationId)
            groupMessagingCoordinator.invalidateSenderKey(
                chatId = conversationId,
                ownerUserId = owner,
                newRevision = snapshot.memberRevision,
            )
        }
        return snapshot.memberRevision
    }

    @Synchronized
    private fun isActiveGeneration(generation: Long): Boolean = started && lifecycleGeneration == generation

    private companion object {
        const val TAG = "MessagingV2Runtime"
    }
}
