package com.maodouchat.feature.matrix.data

import android.content.Context
import android.system.Os
import android.util.Log
import com.maodouchat.feature.matrix.domain.AndroidKeystoreSessionCipher
import com.maodouchat.feature.matrix.domain.MatrixAttachment
import com.maodouchat.feature.matrix.domain.MatrixCreateRoomResult
import com.maodouchat.feature.matrix.domain.MatrixIncomingMessage
import com.maodouchat.feature.matrix.domain.MatrixMessage
import com.maodouchat.feature.matrix.domain.MatrixNotificationTimelinePager
import com.maodouchat.feature.matrix.domain.MatrixMessageKind
import com.maodouchat.feature.matrix.domain.MatrixRoomSummary
import com.maodouchat.feature.matrix.domain.MatrixSdkResult
import com.maodouchat.feature.matrix.domain.MatrixSession
import com.maodouchat.feature.matrix.domain.MatrixStoreKeyProvider
import com.maodouchat.feature.matrix.domain.MatrixStoreMode
import com.maodouchat.feature.matrix.domain.MatrixStoreSecurity
import com.maodouchat.feature.matrix.domain.MatrixSyncState
import com.maodouchat.feature.matrix.domain.MatrixTimelineUpdate
import com.maodouchat.feature.matrix.domain.SharedPreferencesKeyValueStore
import com.maodouchat.feature.matrix.domain.applyTimelineUpdates
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.matrix.rustcomponents.sdk.AttachmentKind
import org.matrix.rustcomponents.sdk.Client
import org.matrix.rustcomponents.sdk.ClientBuilder
import org.matrix.rustcomponents.sdk.CreateRoomParameters
import org.matrix.rustcomponents.sdk.CrossProcessLockConfig
import org.matrix.rustcomponents.sdk.EventOrTransactionId
import org.matrix.rustcomponents.sdk.EventSendState
import org.matrix.rustcomponents.sdk.EventTimelineItem
import org.matrix.rustcomponents.sdk.FileInfo
import org.matrix.rustcomponents.sdk.ImageInfo
import org.matrix.rustcomponents.sdk.LatestEventValue
import org.matrix.rustcomponents.sdk.LogLevel
import org.matrix.rustcomponents.sdk.MediaSource
import org.matrix.rustcomponents.sdk.MessageContent
import org.matrix.rustcomponents.sdk.MessageType
import org.matrix.rustcomponents.sdk.Membership
import org.matrix.rustcomponents.sdk.MsgLikeKind
import org.matrix.rustcomponents.sdk.ProfileDetails
import org.matrix.rustcomponents.sdk.Room
import org.matrix.rustcomponents.sdk.RoomList
import org.matrix.rustcomponents.sdk.RoomListDynamicEntriesController
import org.matrix.rustcomponents.sdk.RoomListEntriesDynamicFilterKind
import org.matrix.rustcomponents.sdk.RoomListEntriesListener
import org.matrix.rustcomponents.sdk.RoomListEntriesUpdate
import org.matrix.rustcomponents.sdk.RoomListEntriesWithDynamicAdaptersResult
import org.matrix.rustcomponents.sdk.RoomListService
import org.matrix.rustcomponents.sdk.RoomNotificationMode
import org.matrix.rustcomponents.sdk.RoomPreset
import org.matrix.rustcomponents.sdk.RoomVisibility
import org.matrix.rustcomponents.sdk.SendAttachmentJoinHandle
import org.matrix.rustcomponents.sdk.Session
import org.matrix.rustcomponents.sdk.SessionVerificationController
import org.matrix.rustcomponents.sdk.SessionVerificationControllerDelegate
import org.matrix.rustcomponents.sdk.SessionVerificationData
import org.matrix.rustcomponents.sdk.SessionVerificationRequestDetails
import org.matrix.rustcomponents.sdk.SlidingSyncVersion
import org.matrix.rustcomponents.sdk.SlidingSyncVersionBuilder
import org.matrix.rustcomponents.sdk.SqliteStoreBuilder
import org.matrix.rustcomponents.sdk.SyncService
import org.matrix.rustcomponents.sdk.SyncServiceState
import org.matrix.rustcomponents.sdk.SyncServiceStateObserver
import org.matrix.rustcomponents.sdk.SyncListenerV2
import org.matrix.rustcomponents.sdk.SyncResponseV2
import org.matrix.rustcomponents.sdk.SyncSettingsV2
import org.matrix.rustcomponents.sdk.TaskHandle
import org.matrix.rustcomponents.sdk.TextMessageContent
import org.matrix.rustcomponents.sdk.Timeline
import org.matrix.rustcomponents.sdk.TimelineDiff
import org.matrix.rustcomponents.sdk.TimelineItem
import org.matrix.rustcomponents.sdk.TimelineItemContent
import org.matrix.rustcomponents.sdk.TimelineListener
import org.matrix.rustcomponents.sdk.TracingConfiguration
import org.matrix.rustcomponents.sdk.UploadParameters
import org.matrix.rustcomponents.sdk.UploadSource
import org.matrix.rustcomponents.sdk.initPlatform

/**
 * Production adapter over matrix-rust-components-kotlin.
 *
 * This is the primary transport from phase 2 on: login, sync, room list,
 * timelines, encrypted send, media upload/download and notification settings
 * all live here. A single [Client] per process backs every screen and the
 * foreground sync service, so the Olm/Megolm machine and its SQLite store are
 * shared instead of being re-created per screen.
 */
object MatrixRustSdk {

    private const val TAG = "MatrixRustSdk"

    @Volatile private var platformInitialized = false
    @Volatile private var androidInitialized = false

    private val lifecycleMutex = Mutex()
    private var scope: CoroutineScope? = null
    private var client: Client? = null
    private var syncService: SyncService? = null
    private var roomList: RoomList? = null
    private var roomListEntriesResult: RoomListEntriesWithDynamicAdaptersResult? = null
    private var roomListController: RoomListDynamicEntriesController? = null
    private var roomListTask: TaskHandle? = null
    private var syncStateTask: TaskHandle? = null
    private var classicSyncTask: TaskHandle? = null
    private var notificationPagerJob: Job? = null
    private var verificationController: SessionVerificationController? = null
    @Volatile private var currentSession: MatrixSession? = null

    private val roomUpdateChannel = Channel<List<RoomListEntriesUpdate>>(Channel.UNLIMITED)
    private val classicRefreshChannel = Channel<Unit>(Channel.CONFLATED)
    private val notificationTimelines = mutableMapOf<String, Job>()
    private val notificationPager = MatrixNotificationTimelinePager(pageSize = 30, maxActive = 90)
    private val notificationModes = mutableMapOf<String, CachedNotificationMode>()

    private val _rooms = MutableStateFlow<List<MatrixRoomSummary>>(emptyList())
    val rooms: StateFlow<List<MatrixRoomSummary>> = _rooms.asStateFlow()

    private val _syncState = MutableStateFlow(MatrixSyncState.IDLE)
    val syncState: StateFlow<MatrixSyncState> = _syncState.asStateFlow()

    private val _syncStatusText = MutableStateFlow("未同步")
    val syncStatusText: StateFlow<String> = _syncStatusText.asStateFlow()

    private val _incomingMessages = MutableSharedFlow<MatrixIncomingMessage>(extraBufferCapacity = 64)
    val incomingMessages: SharedFlow<MatrixIncomingMessage> = _incomingMessages.asSharedFlow()

    private val _verification = MutableStateFlow<MatrixVerificationState>(MatrixVerificationState.Idle)
    val verification: StateFlow<MatrixVerificationState> = _verification.asStateFlow()

    /** Must run once per process before any ClientBuilder is used. */
    fun initializePlatform(context: Context) {
        if (platformInitialized) return
        synchronized(this) {
            if (platformInitialized) return
            if (!androidInitialized) {
                runCatching { org.matrix.rustsdk.Android.init(context.applicationContext) }
                    .onFailure { Log.w(TAG, "Android.init failed", it) }
                androidInitialized = true
            }
            runCatching {
                initPlatform(
                    TracingConfiguration(
                        logLevel = LogLevel.INFO,
                        traceLogPacks = emptyList(),
                        extraTargets = listOf("maodouchat-matrix"),
                        writeToStdoutOrSystem = true,
                        writeToFiles = null,
                        sentryConfig = null,
                    ),
                    /* useLightweightTokioRuntime = */ false,
                )
            }.onFailure { Log.w(TAG, "initPlatform failed", it) }
            platformInitialized = true
        }
    }

    suspend fun login(
        context: Context,
        homeserverUrl: String,
        username: String,
        password: String,
    ): MatrixSession = withContext(Dispatchers.IO) {
        initializePlatform(context)
        val (base, cache) = storeDirs(context)
        val prepared = prepareStore(context, base)
        val client = buildClient(homeserverUrl, base, cache, prepared)
        try {
            client.login(
                username = username,
                password = password,
                initialDeviceName = "Maodouchat Matrix",
                deviceId = null,
            )
            val session = client.session()
            MatrixSession(
                homeserverUrl = homeserverUrl,
                userId = session.userId,
                deviceId = session.deviceId,
                accessToken = session.accessToken,
                refreshToken = session.refreshToken?.takeIf { it.isNotBlank() },
            )
        } finally {
            runCatching { client.close() }
        }
    }

    /**
     * Restores [session], builds the sync service and subscribes to the room
     * list. Idempotent for the same session; a different session tears the old
     * one down first.
     */
    suspend fun start(context: Context, session: MatrixSession): MatrixSdkResult<Unit> =
        lifecycleMutex.withLock {
            withContext(Dispatchers.IO) {
                if (client != null && currentSession == session) {
                    return@withContext MatrixSdkResult.Success(Unit)
                }
                stopLocked()
                runCatching {
                    initializePlatform(context)
                    val (base, cache) = storeDirs(context)
                    val prepared = prepareStore(context, base)
                    val newClient = buildClient(session.homeserverUrl, base, cache, prepared)
                    newClient.restoreSession(
                        Session(
                            accessToken = session.accessToken,
                            refreshToken = session.refreshToken,
                            userId = session.userId,
                            deviceId = session.deviceId,
                            homeserverUrl = session.homeserverUrl,
                            oauthData = null,
                            slidingSyncVersion = SlidingSyncVersion.NONE,
                        ),
                    )
                    val newScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                    client = newClient
                    currentSession = session
                    scope = newScope
                    val controller = runCatching { newClient.getSessionVerificationController() }.getOrNull()
                    verificationController = controller
                    controller?.setDelegate(verificationDelegate)
                    notificationPagerJob = newScope.launch {
                        while (isActive) {
                            delay(3_000)
                            syncNotificationTimelines(_rooms.value)
                        }
                    }

                    val newSyncService = runCatching { newClient.syncService().finish() }.getOrNull()
                    if (newSyncService == null) {
                        Log.i(TAG, "SyncService unavailable (homeserver has no sliding sync); using SDK classic syncV2")
                        startClassicSync(newClient, newScope)
                    } else {
                        syncService = newSyncService
                        syncStateTask = newSyncService.state(object : SyncServiceStateObserver {
                            override fun onUpdate(state: SyncServiceState) {
                                _syncState.value = when (state) {
                                    SyncServiceState.RUNNING -> MatrixSyncState.SYNCING
                                    SyncServiceState.OFFLINE -> MatrixSyncState.OFFLINE
                                    SyncServiceState.ERROR,
                                    SyncServiceState.TERMINATED,
                                    -> MatrixSyncState.ERROR
                                    else -> MatrixSyncState.IDLE
                                }
                                _syncStatusText.value = when (state) {
                                    SyncServiceState.RUNNING -> "SDK 同步中"
                                    SyncServiceState.OFFLINE -> "离线，等待重连"
                                    SyncServiceState.ERROR -> "同步错误"
                                    SyncServiceState.TERMINATED -> "同步已停止"
                                    else -> "SDK 准备中"
                                }
                            }
                        })
                        val newRoomListService = runCatching { newSyncService.roomListService() }.getOrNull()
                        val allRooms = newRoomListService?.let { runCatching { it.allRooms() }.getOrNull() }
                        if (allRooms == null) {
                            Log.w(TAG, "RoomListService unavailable; using client.rooms() refreshes")
                            startClassicRefreshLoop(newClient, newScope)
                        } else {
                            roomList = allRooms
                            val listener = object : RoomListEntriesListener {
                                override fun onUpdate(roomEntriesUpdate: List<RoomListEntriesUpdate>) {
                                    roomUpdateChannel.trySend(roomEntriesUpdate)
                                }
                            }
                            val result = allRooms.entriesWithDynamicAdapters(
                                pageSize = 100u,
                                listener = listener,
                            )
                            roomListEntriesResult = result
                            roomListController = result.controller().also {
                                it.setFilter(RoomListEntriesDynamicFilterKind.NonLeft)
                            }
                            roomListTask = result.entriesStream()
                            newScope.launch { consumeRoomListUpdates() }
                        }
                        newSyncService.start()
                    }
                    Unit
                }.fold(
                    onSuccess = { MatrixSdkResult.Success(Unit) },
                    onFailure = {
                        Log.e(TAG, "Matrix SDK start failed", it)
                        stopLocked()
                        MatrixSdkResult.Failure(it.message ?: "Matrix SDK 启动失败", it)
                    },
                )
            }
        }

    suspend fun stop() {
        lifecycleMutex.withLock { stopLocked() }
    }

    private suspend fun stopLocked() {
        val oldScope = scope
        scope = null
        oldScope?.cancel()
        notificationTimelines.values.forEach { it.cancel() }
        notificationTimelines.clear()
        notificationPagerJob?.cancel()
        notificationPagerJob = null
        notificationPager.reset()
        notificationModes.clear()
        runCatching { verificationController?.setDelegate(null) }
        runCatching { verificationController?.close() }
        verificationController = null
        runCatching { roomListTask?.cancel() }
        runCatching { roomListTask?.close() }
        roomListTask = null
        runCatching { syncStateTask?.cancel() }
        runCatching { syncStateTask?.close() }
        syncStateTask = null
        runCatching { classicSyncTask?.cancel() }
        runCatching { classicSyncTask?.close() }
        classicSyncTask = null
        runCatching { roomListController?.destroy() }
        roomListController = null
        runCatching { roomListEntriesResult?.destroy() }
        roomListEntriesResult = null
        runCatching { roomList?.close() }
        roomList = null
        runCatching { syncService?.stop() }
        runCatching { syncService?.close() }
        syncService = null
        runCatching { client?.close() }
        client = null
        currentSession = null
        _rooms.value = emptyList()
        _syncState.value = MatrixSyncState.IDLE
        _syncStatusText.value = "未同步"
        _verification.value = MatrixVerificationState.Idle
    }

    fun currentSession(): MatrixSession? = currentSession

    /**
     * Homeservers without MSC3575 (including Dendrite 0.15.2) cannot back
     * `SyncService`/`RoomListService`. The Rust SDK's classic `syncV2` loop is
     * still an SDK-driven sync; room summaries are refreshed through
     * `client.rooms()` and timelines still come from the shared store.
     */
    private fun startClassicSync(activeClient: Client, activeScope: CoroutineScope) {
        _syncState.value = MatrixSyncState.SYNCING
        _syncStatusText.value = "SDK 经典同步中"
        classicSyncTask = activeClient.syncV2(
            SyncSettingsV2(timeoutMs = 30_000u, fullState = true),
            object : SyncListenerV2 {
                override fun onUpdate(syncResponse: SyncResponseV2) {
                    _syncState.value = MatrixSyncState.SYNCING
                    _syncStatusText.value = "SDK 经典同步中"
                    classicRefreshChannel.trySend(Unit)
                }
            },
        )
        startClassicRefreshLoop(activeClient, activeScope)
    }

    private fun startClassicRefreshLoop(activeClient: Client, activeScope: CoroutineScope) {
        activeScope.launch {
            classicRefreshChannel.trySend(Unit)
            while (isActive) {
                delay(3_000)
                classicRefreshChannel.trySend(Unit)
            }
        }
        activeScope.launch {
            for (ignored in classicRefreshChannel) refreshClassicRooms(activeClient)
        }
    }

    private suspend fun refreshClassicRooms(activeClient: Client) {
        val summaries = runCatching {
            activeClient.rooms().mapNotNull { mapRoom(it) }
        }.onFailure {
            Log.w(TAG, "client.rooms() refresh failed", it)
        }.getOrDefault(emptyList())
            .sortedByDescending { it.lastMessageTimestamp ?: 0L }
        _rooms.value = summaries
        syncNotificationTimelines(summaries)
    }

    private suspend fun consumeRoomListUpdates() {
        var current: List<MatrixRoomSummary> = emptyList()
        for (updates in roomUpdateChannel) {
            val next = current.toMutableList()
            for (update in updates) {
                when (update) {
                    is RoomListEntriesUpdate.Append -> {
                        next.addAll(update.values.mapNotNull { mapRoom(it) })
                    }
                    is RoomListEntriesUpdate.PushBack -> {
                        mapRoom(update.value)?.let(next::add)
                    }
                    is RoomListEntriesUpdate.PushFront -> {
                        mapRoom(update.value)?.let { next.add(0, it) }
                    }
                    is RoomListEntriesUpdate.Set -> {
                        mapRoom(update.value)?.let { room ->
                            if (update.index.toInt() in next.indices) next[update.index.toInt()] = room
                        }
                    }
                    is RoomListEntriesUpdate.Insert -> {
                        mapRoom(update.value)?.let { room ->
                            if (update.index.toInt() in 0..next.size) next.add(update.index.toInt(), room)
                        }
                    }
                    is RoomListEntriesUpdate.Remove -> {
                        if (update.index.toInt() in next.indices) next.removeAt(update.index.toInt())
                    }
                    is RoomListEntriesUpdate.Reset -> {
                        next.clear()
                        next.addAll(update.values.mapNotNull { mapRoom(it) })
                    }
                    RoomListEntriesUpdate.PopBack -> {
                        if (next.isNotEmpty()) next.removeAt(next.lastIndex)
                    }
                    RoomListEntriesUpdate.PopFront -> {
                        if (next.isNotEmpty()) next.removeAt(0)
                    }
                    RoomListEntriesUpdate.Clear -> next.clear()
                    is RoomListEntriesUpdate.Truncate -> {
                        if (update.length.toInt() in 0..next.size) {
                            next.subList(update.length.toInt(), next.size).clear()
                        }
                    }
                }
            }
            current = next.sortedByDescending { it.lastMessageTimestamp ?: 0L }
            _rooms.value = current
            syncNotificationTimelines(current)
        }
    }

    private suspend fun mapRoom(room: Room): MatrixRoomSummary? = runCatching {
        val info = room.roomInfo()
        val encrypted = room.isEncrypted() ?: false
        val latest = room.latestEvent()
        val remote = latest as? LatestEventValue.Remote
        MatrixRoomSummary(
            roomId = info.id,
            name = info.displayName?.takeIf { it.isNotBlank() } ?: info.id,
            canonicalAlias = info.canonicalAlias?.takeIf { it.isNotBlank() },
            alternativeAliases = info.alternativeAliases.orEmpty().filter { it.isNotBlank() },
            topic = info.topic?.takeIf { it.isNotBlank() },
            avatarUrl = info.avatarUrl?.takeIf { it.isNotBlank() },
            lastMessage = remote?.content?.let(::previewOf),
            lastMessageTimestamp = remote?.timestamp?.toLong()?.takeIf { it > 0 },
            unreadCount = info.notificationCount.toLong(),
            isDirect = info.isDirect,
            isEncrypted = encrypted,
            isInvited = info.membership == Membership.INVITED,
        )
    }.onFailure {
        Log.w(TAG, "mapRoom failed", it)
    }.getOrNull().also {
        runCatching { room.close() }
    }

    private fun previewOf(content: TimelineItemContent): String? {
        val msgLike = content as? TimelineItemContent.MsgLike ?: return null
        return when (val kind = msgLike.content.kind) {
            is MsgLikeKind.Message -> previewOfMessage(kind.content)
            is MsgLikeKind.UnableToDecrypt -> "[加密消息]"
            is MsgLikeKind.Sticker -> "[贴纸]"
            is MsgLikeKind.Poll -> kind.question
            else -> null
        }
    }

    private fun previewOfMessage(message: MessageContent): String = when (val type = message.msgType) {
        is MessageType.Text -> type.content.body
        is MessageType.Notice -> type.content.body
        is MessageType.Emote -> "* ${type.content.body}"
        is MessageType.Image -> "[图片]"
        is MessageType.File -> "[文件] ${type.content.filename}"
        is MessageType.Audio -> "[语音]"
        is MessageType.Video -> "[视频]"
        is MessageType.Gallery -> "[相册]"
        is MessageType.Location -> "[位置]"
        is MessageType.Other -> type.body
        else -> message.body
    }

    suspend fun openTimeline(roomId: String): MatrixSdkResult<MatrixSdkTimeline> =
        runCatching {
            withContext(Dispatchers.IO) {
                val activeClient = client ?: error("Matrix SDK 尚未连接")
                val room = activeClient.getRoom(roomId) ?: error("房间不存在：$roomId")
                val encrypted = runCatching { room.isEncrypted() }.getOrNull() ?: false
                val timeline = room.timeline()
                MatrixSdkTimeline(
                    roomId = roomId,
                    isEncrypted = encrypted,
                    timeline = timeline,
                    room = room,
                )
            }
        }.fold(
            onSuccess = { MatrixSdkResult.Success(it) },
            onFailure = { MatrixSdkResult.Failure(it.message ?: "打开时间线失败", it) },
        )

    suspend fun sendText(roomId: String, text: String): MatrixSdkResult<Unit> =
        runCatching {
            withContext(Dispatchers.IO) {
                val activeClient = client ?: error("Matrix SDK 尚未连接")
                val room = activeClient.getRoom(roomId) ?: error("房间不存在：$roomId")
                try {
                    val timeline = room.timeline()
                    try {
                        val content = timeline.createMessageContent(
                            MessageType.Text(TextMessageContent(body = text, formatted = null)),
                        ) ?: error("无法创建消息内容")
                        timeline.send(content).close()
                    } finally {
                        timeline.close()
                    }
                } finally {
                    room.close()
                }
            }
        }.fold(
            onSuccess = { MatrixSdkResult.Success(Unit) },
            onFailure = { MatrixSdkResult.Failure(it.message ?: "发送失败", it) },
        )

    suspend fun sendAttachment(roomId: String, attachment: MatrixAttachment): MatrixSdkResult<Unit> =
        runCatching {
            withContext(Dispatchers.IO) {
                val activeClient = client ?: error("Matrix SDK 尚未连接")
                val room = activeClient.getRoom(roomId) ?: error("房间不存在：$roomId")
                try {
                    val timeline = room.timeline()
                    try {
                        val upload = UploadParameters(
                            source = UploadSource.File(attachment.path),
                            caption = null,
                            formattedCaption = null,
                            skipCaptionAutoformat = false,
                            mentions = null,
                            inReplyTo = null,
                            extraContentJson = null,
                        )
                        val kind = if (attachment.kind == MatrixAttachment.Kind.IMAGE) {
                            AttachmentKind.Image(
                                imageInfo = ImageInfo(
                                    width = (attachment.width ?: 0).toULong(),
                                    height = (attachment.height ?: 0).toULong(),
                                    mimetype = attachment.mimeType,
                                    size = attachment.size.toULong(),
                                    thumbnailInfo = null,
                                    thumbnailSource = null,
                                    blurhash = null,
                                    isAnimated = null,
                                ),
                                thumbnailSource = null,
                            )
                        } else {
                            AttachmentKind.File(
                                fileInfo = FileInfo(
                                    mimetype = attachment.mimeType,
                                    size = attachment.size.toULong(),
                                    thumbnailInfo = null,
                                    thumbnailSource = null,
                                ),
                            )
                        }
                        val handle: SendAttachmentJoinHandle = timeline.sendAttachment(upload, kind)
                        try {
                            handle.join()
                        } finally {
                            handle.close()
                        }
                    } finally {
                        timeline.close()
                    }
                } finally {
                    room.close()
                }
            }
        }.fold(
            onSuccess = { MatrixSdkResult.Success(Unit) },
            onFailure = { MatrixSdkResult.Failure(it.message ?: "附件发送失败", it) },
        )

    suspend fun createEncryptedRoom(
        name: String,
        inviteUserId: String?,
    ): MatrixSdkResult<MatrixCreateRoomResult> = runCatching {
        withContext(Dispatchers.IO) {
            val activeClient = client ?: error("Matrix SDK 尚未连接")
            val roomId = activeClient.createRoom(
                CreateRoomParameters(
                    name = name,
                    roomVersion = null,
                    federate = true,
                    topic = null,
                    isEncrypted = false,
                    isDirect = false,
                    visibility = RoomVisibility.Custom("private"),
                    preset = RoomPreset.PRIVATE_CHAT,
                    invite = listOfNotNull(inviteUserId?.takeIf { it.isNotBlank() }),
                    avatar = null,
                    powerLevelContentOverride = null,
                    joinRuleOverride = null,
                    historyVisibilityOverride = null,
                    canonicalAlias = null,
                    isSpace = false,
                ),
            )
            val room = activeClient.getRoom(roomId) ?: error("创建后无法读取房间")
            try {
                // The task asks for the explicit enableEncryption() call on a
                // newly created room, rather than only the create-time flag.
                room.enableEncryption()
            } finally {
                room.close()
            }
            MatrixCreateRoomResult(roomId = roomId, encrypted = true)
        }
    }.fold(
        onSuccess = { MatrixSdkResult.Success(it) },
        onFailure = { MatrixSdkResult.Failure(it.message ?: "创建加密房间失败", it) },
    )

    suspend fun invite(roomId: String, userId: String): MatrixSdkResult<Unit> = runCatching {
        withContext(Dispatchers.IO) {
            val room = client?.getRoom(roomId) ?: error("房间不存在：$roomId")
            try {
                room.inviteUserById(userId)
            } finally {
                room.close()
            }
        }
    }.fold(
        onSuccess = { MatrixSdkResult.Success(Unit) },
        onFailure = { MatrixSdkResult.Failure(it.message ?: "邀请失败", it) },
    )

    suspend fun acceptInvite(roomId: String): MatrixSdkResult<Unit> = runCatching {
        withContext(Dispatchers.IO) {
            val room = client?.getRoom(roomId) ?: error("房间不存在：$roomId")
            try {
                room.join()
            } finally {
                room.close()
            }
        }
    }.fold(
        onSuccess = { MatrixSdkResult.Success(Unit) },
        onFailure = { MatrixSdkResult.Failure(it.message ?: "加入房间失败", it) },
    )

    suspend fun notificationMode(roomId: String): RoomNotificationMode {
        val now = System.currentTimeMillis()
        notificationModes[roomId]?.takeIf { now - it.at < 5 * 60_000 }?.let { return it.mode }
        val mode = runCatching {
            client?.getNotificationSettings()
                ?.getRoomNotificationSettings(roomId, false, false)
                ?.mode
        }.getOrNull() ?: RoomNotificationMode.ALL_MESSAGES
        notificationModes[roomId] = CachedNotificationMode(mode, now)
        return mode
    }

    suspend fun setRoomNotificationMode(
        roomId: String,
        mode: RoomNotificationMode,
    ): MatrixSdkResult<Unit> = runCatching {
        val settings = client?.getNotificationSettings() ?: error("Matrix SDK 尚未连接")
        settings.setRoomNotificationMode(roomId, mode)
        notificationModes.remove(roomId)
    }.fold(
        onSuccess = { MatrixSdkResult.Success(Unit) },
        onFailure = { MatrixSdkResult.Failure(it.message ?: "更新通知设置失败", it) },
    )

    suspend fun loadThumbnail(mxcUrl: String, width: Int = 640, height: Int = 640): ByteArray? =
        withContext(Dispatchers.IO) {
            val thumbnail = runCatching {
                val source = MediaSource.fromUrl(mxcUrl)
                try {
                    client?.getMediaThumbnail(
                        mediaSource = source,
                        width = width.toULong(),
                        height = height.toULong(),
                        animated = true,
                    )
                } finally {
                    source.close()
                }
            }.onFailure { Log.w(TAG, "thumbnail failed", it) }.getOrNull()
            // Dendrite/older media repos can reject thumbnails for valid images
            // ("unknown format"); fall back to the full media bytes and let the
            // UI scale them down.
            thumbnail ?: loadMedia(mxcUrl)
        }

    suspend fun loadMedia(mxcUrl: String): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            val source = MediaSource.fromUrl(mxcUrl)
            try {
                client?.getMediaContent(source)
            } finally {
                source.close()
            }
        }.onFailure { Log.w(TAG, "media download failed", it) }.getOrNull()
    }

    suspend fun requestDeviceVerification(): MatrixSdkResult<Unit> = runCatching {
        verificationController?.requestDeviceVerification() ?: error("验证控制器未就绪")
    }.fold(
        onSuccess = { MatrixSdkResult.Success(Unit) },
        onFailure = { MatrixSdkResult.Failure(it.message ?: "请求设备验证失败", it) },
    )

    suspend fun acceptVerification(): MatrixSdkResult<Unit> = runCatching {
        verificationController?.acceptVerificationRequest() ?: error("验证控制器未就绪")
    }.fold(
        onSuccess = { MatrixSdkResult.Success(Unit) },
        onFailure = { MatrixSdkResult.Failure(it.message ?: "接受验证失败", it) },
    )

    suspend fun startSasVerification(): MatrixSdkResult<Unit> = runCatching {
        verificationController?.startSasVerification() ?: error("验证控制器未就绪")
    }.fold(
        onSuccess = { MatrixSdkResult.Success(Unit) },
        onFailure = { MatrixSdkResult.Failure(it.message ?: "启动 SAS 失败", it) },
    )

    suspend fun approveVerification(): MatrixSdkResult<Unit> = runCatching {
        verificationController?.approveVerification() ?: error("验证控制器未就绪")
    }.fold(
        onSuccess = { MatrixSdkResult.Success(Unit) },
        onFailure = { MatrixSdkResult.Failure(it.message ?: "确认验证失败", it) },
    )

    suspend fun cancelVerification(): MatrixSdkResult<Unit> = runCatching {
        verificationController?.cancelVerification() ?: error("验证控制器未就绪")
        _verification.value = MatrixVerificationState.Cancelled
    }.fold(
        onSuccess = { MatrixSdkResult.Success(Unit) },
        onFailure = { MatrixSdkResult.Failure(it.message ?: "取消验证失败", it) },
    )

    private val verificationDelegate = object : SessionVerificationControllerDelegate {
        override fun didReceiveVerificationRequest(details: SessionVerificationRequestDetails) {
            _verification.value = MatrixVerificationState.Requested(
                deviceId = details.deviceId,
                deviceName = details.deviceDisplayName,
                senderId = details.senderProfile.userId,
                flowId = details.flowId,
            )
        }

        override fun didAcceptVerificationRequest() {
            _verification.value = MatrixVerificationState.Accepted
        }

        override fun didStartSasVerification() {
            _verification.value = MatrixVerificationState.WaitingForSas
        }

        override fun didReceiveVerificationData(data: SessionVerificationData) {
            when (data) {
                is SessionVerificationData.Emojis -> {
                    _verification.value = MatrixVerificationState.Compare(
                        values = data.emojis.map { "${it.symbol()} ${it.description()}" },
                    )
                }
                is SessionVerificationData.Decimals -> {
                    _verification.value = MatrixVerificationState.Compare(
                        values = data.values.map { it.toString() },
                    )
                }
                else -> Unit
            }
        }

        override fun didFail() {
            _verification.value = MatrixVerificationState.Failed("验证失败")
        }

        override fun didCancel() {
            _verification.value = MatrixVerificationState.Cancelled
        }

        override fun didFinish() {
            _verification.value = MatrixVerificationState.Done
        }
    }

    private fun syncNotificationTimelines(rooms: List<MatrixRoomSummary>) {
        val activeScope = scope ?: return
        val summaryById = rooms.associateBy { it.roomId }
        val plan = notificationPager.update(rooms.map { it.roomId })
        plan.unsubscribe.forEach { roomId ->
            notificationTimelines.remove(roomId)?.cancel()
        }
        plan.subscribe.forEach { roomId ->
            val summary = summaryById[roomId] ?: return@forEach
            if (notificationTimelines.containsKey(roomId)) return@forEach
            notificationTimelines[roomId] = activeScope.launch {
                runCatching { subscribeNotificationTimeline(summary) }
                    .onFailure { Log.w(TAG, "notification timeline $roomId failed", it) }
            }
        }
    }

    private suspend fun subscribeNotificationTimeline(summary: MatrixRoomSummary) {
        val activeClient = client ?: return
        val notifyScope = scope ?: return
        val room = activeClient.getRoom(summary.roomId) ?: return
        val timeline = room.timeline()
        val seen = mutableSetOf<String>()
        var initialized = false
        val listener = object : TimelineListener {
            override fun onUpdate(diff: List<TimelineDiff>) {
                val events = diff.flatMap { it.newEvents() }
                if (!initialized) {
                    seen.addAll(events.mapNotNull { it.eventIdOrNull() })
                    initialized = true
                    return
                }
                events.forEach { event ->
                    val eventId = event.eventIdOrNull() ?: return@forEach
                    if (!seen.add(eventId)) return@forEach
                    if (!event.isRemote || event.isOwn) return@forEach
                    val message = MatrixSdkEventMapper.map(event, summary.roomId, summary.isEncrypted)
                        ?: return@forEach
                    if (message.sendState == MatrixMessage.SendState.SENDING) return@forEach
                    notifyScope.launch {
                        val mode = notificationMode(summary.roomId)
                        _incomingMessages.tryEmit(
                            MatrixIncomingMessage(
                                eventId = message.eventId,
                                roomId = summary.roomId,
                                roomName = summary.name,
                                senderId = message.senderId,
                                senderName = message.senderName,
                                body = message.body,
                                kind = message.kind,
                                timestamp = message.timestamp,
                                isOwn = message.isOwn,
                                isMuted = mode == RoomNotificationMode.MUTE,
                                isEncryptedRoom = summary.isEncrypted,
                            ),
                        )
                    }
                }
            }
        }
        val task = timeline.addListener(listener)
        try {
            awaitCancellation()
        } finally {
            runCatching { task.cancel() }
            runCatching { task.close() }
            runCatching { timeline.close() }
            runCatching { room.close() }
        }
    }

    private fun TimelineDiff.newEvents(): List<EventTimelineItem> = when (this) {
        is TimelineDiff.Append -> values.mapNotNull { it.asEvent() }
        is TimelineDiff.PushBack -> listOfNotNull(value.asEvent())
        is TimelineDiff.PushFront -> listOfNotNull(value.asEvent())
        is TimelineDiff.Insert -> listOfNotNull(value.asEvent())
        is TimelineDiff.Set -> listOfNotNull(value.asEvent())
        is TimelineDiff.Reset -> values.mapNotNull { it.asEvent() }
        else -> emptyList()
    }

    private fun EventTimelineItem.eventIdOrNull(): String? = when (val id = eventOrTransactionId) {
        is EventOrTransactionId.EventId -> id.eventId
        is EventOrTransactionId.TransactionId -> "local-${id.transactionId}"
        else -> null
    }

    private fun storeDirs(context: Context): Pair<File, File> {
        val base = File(context.filesDir, "matrix").apply { mkdirs() }
        val cache = File(context.cacheDir, "matrix").apply { mkdirs() }
        return base to cache
    }

    private suspend fun buildClient(
        homeserverUrl: String,
        filesDir: File,
        cacheDir: File,
        prepared: StorePreparation,
    ): Client {
        Os.setenv("RUST_BACKTRACE", "1", true)
        val base = {
            val sqliteStore = SqliteStoreBuilder(
                dataPath = File(filesDir, "sdk-data").apply { mkdirs() }.absolutePath,
                cachePath = File(cacheDir, "sdk-cache").apply { mkdirs() }.absolutePath,
            )
            prepared.key?.let(sqliteStore::key)
            ClientBuilder()
                .homeserverUrl(homeserverUrl)
                .sqliteStore(sqliteStore)
                .crossProcessLockConfig(CrossProcessLockConfig.SingleProcess)
        }
        val client = runCatching {
            base().slidingSyncVersionBuilder(SlidingSyncVersionBuilder.DISCOVER_STABLE).build()
        }.recoverCatching {
            base().slidingSyncVersionBuilder(SlidingSyncVersionBuilder.DISCOVER_UNSTABLE).build()
        }.getOrElse { discoveryError ->
            Log.i(
                TAG,
                "Homeserver has no sliding sync (${discoveryError.message}); building with NONE",
            )
            base().slidingSyncVersionBuilder(SlidingSyncVersionBuilder.NONE).build()
        }
        if (prepared.markEncrypted) {
            MatrixStoreSecurity.markEncrypted(File(filesDir, "sdk-data"))
        }
        return client
    }

    private fun prepareStore(context: Context, filesDir: File): StorePreparation {
        val storeDir = File(filesDir, "sdk-data")
        if (!MatrixStoreSecurity.SQLITE_ENCRYPTION_SUPPORTED) {
            Log.w(
                TAG,
                "SDK SQLite has no SQLCipher support; token is Keystore-encrypted, DB stays plaintext",
            )
            return StorePreparation(null, markEncrypted = false)
        }
        val prefs = context.getSharedPreferences("maodouchat_matrix_session", Context.MODE_PRIVATE)
        val keyProvider = MatrixStoreKeyProvider(
            store = SharedPreferencesKeyValueStore(prefs),
            cipher = AndroidKeystoreSessionCipher("maodouchat_matrix_store_key_v1"),
        )
        return when (MatrixStoreSecurity.inspect(storeDir)) {
            MatrixStoreMode.ENCRYPTED -> {
                val key = keyProvider.load()
                if (key == null) {
                    MatrixStoreSecurity.archiveBrokenStore(context)
                    StorePreparation(keyProvider.createNew(), markEncrypted = true)
                } else {
                    StorePreparation(key, markEncrypted = false)
                }
            }
            MatrixStoreMode.NEW_ENCRYPTED -> {
                StorePreparation(keyProvider.getOrCreate(), markEncrypted = true)
            }
            MatrixStoreMode.LEGACY_UNENCRYPTED -> {
                Log.i(TAG, "Legacy unencrypted SDK store detected; keeping it until logout/login")
                StorePreparation(null, markEncrypted = false)
            }
        }
    }

    private data class StorePreparation(
        val key: ByteArray?,
        val markEncrypted: Boolean,
    )

    private data class CachedNotificationMode(val mode: RoomNotificationMode, val at: Long)
}

sealed interface MatrixVerificationState {
    data object Idle : MatrixVerificationState
    data class Requested(
        val deviceId: String,
        val deviceName: String?,
        val senderId: String,
        val flowId: String,
    ) : MatrixVerificationState
    data object Accepted : MatrixVerificationState
    data object WaitingForSas : MatrixVerificationState
    data class Compare(val values: List<String>) : MatrixVerificationState
    data object Done : MatrixVerificationState
    data object Cancelled : MatrixVerificationState
    data class Failed(val reason: String) : MatrixVerificationState
}

/** Back-pagination page size and the wait for the SDK listener to apply it. */
private const val DEFAULT_HISTORY_PAGE_SIZE = 50
private const val HISTORY_PAGE_TIMEOUT_MS = 8_000L

/**
 * One live room timeline. The SDK pushes `TimelineDiff`s; this class reduces
 * them into an immutable list the Compose layer can observe.
 */
class MatrixSdkTimeline internal constructor(
    val roomId: String,
    val isEncrypted: Boolean,
    private val timeline: Timeline,
    private val room: Room,
) {

    private val _messages = MutableStateFlow<List<MatrixMessage>>(emptyList())
    val messages: StateFlow<List<MatrixMessage>> = _messages.asStateFlow()

    private var task: TaskHandle? = null
    private var closed = false

    private val listener = object : TimelineListener {
        override fun onUpdate(diff: List<TimelineDiff>) {
            val updates = diff.mapNotNull { it.toUpdate() }
            if (updates.isNotEmpty()) {
                _messages.value = _messages.value.applyTimelineUpdates(updates)
            }
        }
    }

    suspend fun subscribe() {
        if (task == null && !closed) {
            task = timeline.addListener(listener)
        }
    }

    /**
     * Loads one older page into this timeline.
     *
     * Returns the SDK's "more history may exist" flag so a caller can stop
     * paging. The listener applies the new page as a diff on the SDK thread,
     * so wait briefly for [messages] to grow before returning; otherwise a
     * search loop could re-scan the same window.
     */
    suspend fun loadOlderPage(pageSize: Int = DEFAULT_HISTORY_PAGE_SIZE): Boolean {
        if (closed) return false
        val before = _messages.value.size
        val more = withContext(Dispatchers.IO) {
            timeline.paginateBackwards(pageSize.toUShort())
        }
        if (_messages.value.size != before) return more
        withTimeoutOrNull(HISTORY_PAGE_TIMEOUT_MS) {
            messages.first { it.size != before }
        }
        return more
    }

    fun close() {
        if (closed) return
        closed = true
        runCatching { task?.cancel() }
        runCatching { task?.close() }
        task = null
        runCatching { timeline.close() }
        runCatching { room.close() }
    }

    private fun TimelineDiff.toUpdate(): MatrixTimelineUpdate? = when (this) {
        is TimelineDiff.Append -> MatrixTimelineUpdate.Append(values.mapNotNull { item ->
            MatrixSdkEventMapper.map(item, roomId, isEncrypted)
        })
        is TimelineDiff.PushBack -> MatrixSdkEventMapper.map(value, roomId, isEncrypted)
            ?.let(MatrixTimelineUpdate::PushBack)
        is TimelineDiff.PushFront -> MatrixSdkEventMapper.map(value, roomId, isEncrypted)
            ?.let(MatrixTimelineUpdate::PushFront)
        is TimelineDiff.Insert -> MatrixSdkEventMapper.map(value, roomId, isEncrypted)?.let {
            MatrixTimelineUpdate.Insert(index.toInt(), it)
        }
        is TimelineDiff.Set -> MatrixSdkEventMapper.map(value, roomId, isEncrypted)?.let {
            MatrixTimelineUpdate.Set(index.toInt(), it)
        }
        is TimelineDiff.Remove -> MatrixTimelineUpdate.Remove(index.toInt())
        is TimelineDiff.Truncate -> MatrixTimelineUpdate.Truncate(length.toInt())
        is TimelineDiff.Reset -> MatrixTimelineUpdate.Reset(values.mapNotNull { item ->
            MatrixSdkEventMapper.map(item, roomId, isEncrypted)
        })
        TimelineDiff.PopBack -> MatrixTimelineUpdate.PopBack
        TimelineDiff.PopFront -> MatrixTimelineUpdate.PopFront
        TimelineDiff.Clear -> MatrixTimelineUpdate.Clear
        else -> null
    }
}

/** Stateless translation from SDK timeline items to the feature's model. */
internal object MatrixSdkEventMapper {
    fun map(item: TimelineItem, roomId: String, encryptedRoom: Boolean): MatrixMessage? {
        val event = item.asEvent() ?: return null
        return map(event, roomId, encryptedRoom)
    }

    fun map(event: EventTimelineItem, roomId: String, encryptedRoom: Boolean): MatrixMessage? {
        val msgLike = event.content as? TimelineItemContent.MsgLike ?: return null
        val senderName = (event.senderProfile as? ProfileDetails.Ready)?.displayName
        val base = MatrixMessage(
            eventId = when (val id = event.eventOrTransactionId) {
                is EventOrTransactionId.EventId -> id.eventId
                is EventOrTransactionId.TransactionId -> "local-${id.transactionId}"
                else -> return null
            },
            roomId = roomId,
            senderId = event.sender,
            senderName = senderName,
            body = "",
            timestamp = event.timestamp.toLong(),
            isOwn = event.isOwn,
            sendState = event.localSendState.toSendState(),
            isEncryptedRoom = encryptedRoom,
        )
        return when (val kind = msgLike.content.kind) {
            is MsgLikeKind.Message -> fromContent(base, kind.content)
            is MsgLikeKind.UnableToDecrypt -> base.copy(
                body = "无法解密的消息",
                kind = MatrixMessageKind.ENCRYPTED,
                decryptionFailed = true,
            )
            is MsgLikeKind.Sticker -> base.copy(
                body = kind.body,
                kind = MatrixMessageKind.IMAGE,
                mediaUrl = kind.source.url(),
                mimeType = kind.info.mimetype,
                mediaWidth = kind.info.width?.toInt(),
                mediaHeight = kind.info.height?.toInt(),
                mediaSize = kind.info.size?.toLong(),
                fileName = "sticker.webp",
            )
            is MsgLikeKind.Poll -> base.copy(
                body = kind.question,
                kind = MatrixMessageKind.OTHER,
            )
            else -> base.copy(
                body = "[不支持的消息]",
                kind = MatrixMessageKind.OTHER,
            )
        }
    }

    private fun fromContent(base: MatrixMessage, message: MessageContent): MatrixMessage {
        return when (val type = message.msgType) {
            is MessageType.Text -> base.copy(body = type.content.body, kind = MatrixMessageKind.TEXT)
            is MessageType.Notice -> base.copy(body = type.content.body, kind = MatrixMessageKind.NOTICE)
            is MessageType.Emote -> base.copy(body = "* ${type.content.body}", kind = MatrixMessageKind.TEXT)
            is MessageType.Image -> base.copy(
                body = type.content.filename.ifBlank { "[图片]" },
                kind = MatrixMessageKind.IMAGE,
                mediaUrl = type.content.source.url(),
                fileName = type.content.filename,
                mimeType = type.content.info?.mimetype,
                mediaWidth = type.content.info?.width?.toInt(),
                mediaHeight = type.content.info?.height?.toInt(),
                mediaSize = type.content.info?.size?.toLong(),
            )
            is MessageType.File -> base.copy(
                body = type.content.filename.ifBlank { "[文件]" },
                kind = MatrixMessageKind.FILE,
                mediaUrl = type.content.source.url(),
                fileName = type.content.filename,
                mimeType = type.content.info?.mimetype,
                mediaSize = type.content.info?.size?.toLong(),
            )
            is MessageType.Audio -> base.copy(
                body = type.content.filename.ifBlank { "[语音]" },
                kind = MatrixMessageKind.FILE,
                mediaUrl = type.content.source.url(),
                fileName = type.content.filename,
                mimeType = type.content.info?.mimetype,
                mediaSize = type.content.info?.size?.toLong(),
            )
            is MessageType.Video -> base.copy(
                body = type.content.filename.ifBlank { "[视频]" },
                kind = MatrixMessageKind.FILE,
                mediaUrl = type.content.source.url(),
                fileName = type.content.filename,
                mimeType = type.content.info?.mimetype,
                mediaSize = type.content.info?.size?.toLong(),
            )
            is MessageType.Gallery -> base.copy(body = "[相册]", kind = MatrixMessageKind.OTHER)
            is MessageType.Location -> base.copy(body = "[位置]", kind = MatrixMessageKind.OTHER)
            is MessageType.Other -> base.copy(body = type.body, kind = MatrixMessageKind.OTHER)
            else -> base.copy(body = message.body, kind = MatrixMessageKind.OTHER)
        }
    }

    private fun EventSendState?.toSendState(): MatrixMessage.SendState = when (this) {
        null, is EventSendState.Sent -> MatrixMessage.SendState.SENT
        is EventSendState.NotSentYet -> MatrixMessage.SendState.SENDING
        is EventSendState.SendingFailed -> MatrixMessage.SendState.FAILED
        else -> MatrixMessage.SendState.SENT
    }
}
