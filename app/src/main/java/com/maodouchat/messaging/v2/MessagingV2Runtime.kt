package com.maodouchat.messaging.v2

import android.util.Log
import com.maodouchat.MaodouchatApp
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.realtime.RealtimeDomainEvent
import com.maodouchat.core.realtime.RealtimeEventDispatcher
import com.maodouchat.core.realtime.SyncCoordinator
import com.maodouchat.data.repository.ChannelPublisherSettingsSyncRuntime
import com.maodouchat.data.repository.LocalMessageStore
import com.maodouchat.domain.conversation.ChatTopicSendEvent
import com.maodouchat.domain.messaging.InboxSyncLimits
import com.maodouchat.domain.messaging.OutboxKind
import com.maodouchat.domain.messaging.OutboxState
import com.maodouchat.domain.messaging.outboxTopicId
import com.maodouchat.network.ApiService
import com.maodouchat.network.TokenManager
import com.maodouchat.network.WebSocketClient
import com.maodouchat.network.api.SyncApiClient
import com.maodouchat.security.SecureSessionManager
import com.maodouchat.sync.ChannelCommentEventBus
import com.maodouchat.sync.SharedPrefsSyncCursorStore
import com.maodouchat.watermark.InboundWatermarkBadgeResolver
import com.maodouchat.watermark.WatermarkKeyStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine

/**
 * Process-scoped lifecycle owner for durable v2 transport convergence.
 *
 * 它是 `domain:messaging` 里 [com.maodouchat.domain.messaging.MessagingV2Runtime] 端口的生产实现
 * （同名不同角色，不是重复实现）：domain 侧只有接口与 `OutboxState`，装配与生命周期在这里。
 */
class MessagingV2Runtime(
    private val app: MaodouchatApp,
    private val scope: CoroutineScope,
    private val realtimeDispatcher: RealtimeEventDispatcher? = null,
) : com.maodouchat.domain.messaging.MessagingV2Runtime {
    private val tokenManager = TokenManager.getInstance(app)
    private val messageStore = LocalMessageStore(app.database.messageDao(), app.database)
    private val dao = app.database.messagingV2Dao()
    private val snapshotCache = MessagingV2ConversationSnapshotCache()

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

    private val userEventSyncHost: MessagingV2UserEventSyncHost = MessagingV2UserEventSyncHost(
        coordinatorFactory = { ownerUserId, listener ->
            SyncCoordinator(
                api = SyncApiClient,
                cursorStore = SharedPrefsSyncCursorStore(
                    context = app,
                    userId = ownerUserId,
                ),
                listener = listener,
            )
        },
        onInvalidateConversationSnapshot = snapshotCache::invalidate,
        // 频道新评论：向评论面板发送提示（不解密、不写库——评论正文仍由频道评论 API 拉取）。
        onChannelComment = ChannelCommentEventBus::publish,
        onChannelPublisherSettings = { ownerUserId, channelId, eventVersion ->
            lifecycle.activeGeneration()?.let { generation ->
                lifecycle.launchScoped(generation) {
                    ChannelPublisherSettingsSyncRuntime.get(app).syncChannel(
                        channelId = channelId,
                        ownerUserId = ownerUserId,
                        eventVersion = eventVersion,
                    )
                }
            }
        },
    )

    private val lifecycle: MessagingV2RuntimeLifecycle = MessagingV2RuntimeLifecycle(
        scope = scope,
        pollIntervalMs = InboxSyncLimits.POLL_INTERVAL_MS,
        onSync = { performSync() },
        onResetState = {
            userEventSyncHost.reset()
            snapshotCache.clear()
        },
        onStarted = { generation -> Log.i(TAG, "started generation=$generation") },
        onSyncSkipped = { Log.w(TAG, "syncNow skipped: runtime not started") },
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
    private val groupEpochRefresher by lazy {
        MessagingV2GroupEpochRefresher(
            currentOwnerUserId = tokenManager::getUserId,
            currentToken = tokenManager::getToken,
            isPurgeInProgress = SecureSessionManager::isPurgeInProgress,
            fetchSnapshot = { token, conversationId ->
                ApiService.getConversationSnapshotV2(token, conversationId)
                    .map { snapshot ->
                        GroupEpochSnapshot(
                            isGroup = snapshot.isGroup,
                            memberRevision = snapshot.memberRevision,
                        )
                    }
            },
            advanceMemberRevision = { conversationId, newRevision ->
                app.database.chatDao().advanceMemberRevision(conversationId, newRevision)
            },
            invalidateSnapshot = snapshotCache::invalidate,
            invalidateSenderKey = { conversationId, owner, newRevision ->
                groupMessagingCoordinator.invalidateSenderKey(
                    chatId = conversationId,
                    ownerUserId = owner,
                    newRevision = newRevision,
                )
            },
            onFailure = { conversationId, error ->
                Log.w(TAG, "v2 future epoch snapshot refresh failed for $conversationId: ${error.message}")
            },
        )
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
                    groupEpochRefresher.refresh(envelope.conversationId)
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

    internal fun start() {
        lifecycle.start { generation ->
            bindMessagingV2Events(
                registrar = this,
                generation = generation,
                realtimeDispatcher = realtimeDispatcher,
                webSocketEvents = WebSocketClient.events,
                isActiveGeneration = lifecycle::isActiveGeneration,
                currentOwnerUserId = tokenManager::getUserId,
                onServerPtsHint = userEventSyncHost::recordServerPtsHint,
                onSync = lifecycle::syncOnce,
                onGroupRevisionChanged = snapshotCache::invalidateConversation,
                onConnected = snapshotCache::clear,
            )
        }
    }

    /**
     * Cancels every job that captured the current database-backed collaborators and waits for any
     * in-flight convergence to leave the exclusive sync gate. A subsequent [start] binds fresh jobs only.
     */
    internal suspend fun stop() = lifecycle.stop()

    /** 删库重建后的运行状态观测点（也供 instrumented 回归断言）。 */
    fun isStarted(): Boolean = lifecycle.isStarted()

    internal suspend fun syncNow() {
        lifecycle.activeGeneration()?.let { generation ->
            Log.d(TAG, "syncNow generation=$generation")
        }
        lifecycle.syncNow()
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
    ) = lifecycle.runExclusive {
        if (
            tokenManager.getUserId() != ownerUserId ||
            MaodouchatApp.currentSessionGeneration() != sessionGeneration ||
            SecureSessionManager.isPurgeInProgress()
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

    private suspend fun performSync(): Boolean {
        val token = tokenManager.getToken()?.takeIf(String::isNotBlank) ?: return false
        val owner = tokenManager.getUserId()?.takeIf(String::isNotBlank) ?: return false
        if (!app.signalProtocol.isLocalCryptoReadyFor(owner)) return false
        val deviceId = app.signalProtocol.getDeviceId()
        var shouldWakeInbox = false
        convergeTransportStages(
            syncInbox = { inboxSynchronizer.sync(token, owner, deviceId) },
            flushOutbox = { outboxCoordinator.flush(token, owner) },
            onDeferred = { stage, error ->
                Log.w(TAG, "v2 $stage convergence deferred: ${error.message}")
            },
            syncUserEvents = {
                if (deviceId > 0) {
                    shouldWakeInbox = userEventSyncHost.syncOnce(owner, token)
                }
            },
        )
        return shouldWakeInbox
    }

    private fun wakeTransport() = lifecycle.wake()

    private companion object {
        const val TAG = "MessagingV2Runtime"
    }
}
