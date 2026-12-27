package com.maodouchat.network

import com.maodouchat.core.model.*
import com.maodouchat.core.realtime.NonReplayingEventBus
import com.maodouchat.core.realtime.RealtimeTransport
import com.maodouchat.core.realtime.RealtimeTransportEvent
import com.maodouchat.core.realtime.WebSocketCloseReasonPolicy
import com.maodouchat.core.realtime.WebSocketSessionGate
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** `WebSocketTransport` 与单元测试共享的 JSON 解码配置（忽略未知字段以保持向前兼容）。 */
internal val webSocketTransportJson = Json { ignoreUnknownKeys = true }

/** 顶层纯函数封装 `INBOX_AVAILABLE_V2` 解码，避免单测触发 `WebSocketTransport` 单例初始化。 */
internal fun decodeInboxAvailableV2Event(payload: String): WebSocketEvent =
    parseInboxAvailableV2Event(payload, webSocketTransportJson)

/**
 * WebSocket 客户端（单例 + 自动重连）
 */
internal object WebSocketTransport : RealtimeTransport {

    private const val INITIAL_RECONNECT_DELAY_MS = 1_000L
    private const val MAX_RECONNECT_DELAY_MS = 30_000L
    // 借鉴 Ideaura 的保活思路，重连永不"永久死亡"。
    // 前 MAX_FAST_RECONNECT_ATTEMPTS 次按指数退避快速重试；超出后改为每 RECONNECT_SLOW_INTERVAL_MS 的低频保活重试（网络恢复/服务端重启后自动恢复），彻底杜绝"断线 20 次后永久静默"。
    private const val MAX_FAST_RECONNECT_ATTEMPTS = 20
    private const val RECONNECT_SLOW_INTERVAL_MS = 60_000L

    // Ideaura 式应用层心跳 + 连接看门狗
    // Ideaura 的做法：MQTT-over-WebSocket 订阅个人 inbox 主题，OkHttp ping 5s、读不超时、5s 看门狗，收到 publish 直接弹通知。我们对应实现：
    // ① 握手即绑定用户（等价于"订阅个人 inbox 主题"，少一次 SUBSCRIBE 往返，服务端 sendToUser 定向投递）；
    // ② 应用层 PING/PONG 帧，协议层 ping 可能被 NAT/代理吞掉，应用层心跳确定性检测死连接（20s 发 PING，30s 无流量即掐断重连）；
    // ③ 连接看门狗，发起连接 8s 内未 onOpen 即取消并重试（Ideaura 为 5s）。
    private const val HEARTBEAT_INTERVAL_MS = 20_000L
    private const val HEARTBEAT_DEAD_AFTER_MS = 30_000L
    private const val CONNECT_WATCHDOG_MS = 8_000L

    private val json = webSocketTransportJson
    private var webSocket: WebSocket? = null
    // readTimeout=0：长连接读不超时，靠应用层心跳判定死连接（Ideaura 同款）
    private val client = HttpClients.webSocket()

    // 业务事件不能向新订阅者重放，否则新页面可能重复处理旧消息、删除或群变更。
    // 来电 offer 由 IncomingCallCoordinator 和服务端 pending signaling 持久承接。
    // 事件桥接协程挂在独立作用域：不随连接生命周期 reset，避免重连期间队列积压被取消。
    private val eventScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    private val eventBus = NonReplayingEventBus<RealtimeTransportEvent>(capacity = 64, scope = eventScope)
    override val events: SharedFlow<RealtimeTransportEvent> = eventBus.flow
    private val sessionGate = WebSocketSessionGate()

    @Volatile
    private var isConnected = false
    private val connecting = java.util.concurrent.atomic.AtomicBoolean(false)

    @Volatile
    private var shouldReconnect = false

    private var reconnectJob: Job? = null
    private val refreshCoordinator = WebSocketRefreshReconnectCoordinator(
        scope = { scope },
        shouldReconnect = { shouldReconnect },
        currentAccessToken = { authToken.get() },
        refreshAccessToken = { failedToken ->
            ApiService.refreshAccessTokenForCurrentSession(failedToken)
        },
        isSessionAlive = { TokenManager.getInstanceOrNull()?.isLoggedIn() == true },
        onRefreshedToken = { refreshed ->
            authToken.set(refreshed)
            scheduleReconnect()
        },
        onRefreshFailureRetry = { delayMs -> scheduleReconnectWithBaseDelay(delayMs) },
        onSessionDead = { shouldReconnect = false },
    )
    // 应用层心跳，最近一次收到任何帧（含 PONG）的时刻；心跳协程据此判定死连接
    private val lastTrafficAt = java.util.concurrent.atomic.AtomicLong(0L)
    private var heartbeatJob: Job? = null
    private var connectWatchdogJob: Job? = null
    // AtomicLong 保证 reconnectDelayMs 在 OkHttp 回调线程和重连协程之间可见且原子
    private val reconnectDelayMs = AtomicLong(INITIAL_RECONNECT_DELAY_MS)
    // 重连尝试计数器，达到 MAX_RECONNECT_ATTEMPTS 后停止重连，等用户手动操作（如重新登录、检查网络）
    private val reconnectAttempts = java.util.concurrent.atomic.AtomicInteger(0)
    private val connectionGeneration = AtomicLong(0L)

    // AtomicReference 保证在多线程重连和主线程 connect() 之间读到的 URL/token 对是完整的
    private val serverUrl = AtomicReference<String?>(null)
    private val authToken = AtomicReference<String?>(null)

    // 带 parent Job，使 disconnect() 能取消所有重连子协程
    // cancel 后必须通过 resetConnectionScope() 重建；Job 被 cancel 后不可复用
    @Volatile
    private var connectionParent: Job = SupervisorJob()
    private val scope get() = CoroutineScope(connectionParent + Dispatchers.IO)

    private fun resetConnectionScope() {
        if (connectionParent.isActive) connectionParent.cancel()
        connectionParent = SupervisorJob()
    }

    override fun open(serverUrl: String, accessToken: String, reconnect: Boolean): Long? {
        return if (connect(serverUrl, accessToken, isReconnect = reconnect)) {
            connectionGeneration.get().takeIf { it > 0L }
        } else {
            null
        }
    }

    @Synchronized
    internal fun connect(newServerUrl: String, newToken: String, isReconnect: Boolean = false, reconnectSession: Long? = null): Boolean {
        // 8.33 修复（登出↔重连竞态）：重连 job 在 delay 后可能晚于 disconnect() 执行：
        // disconnect() 先置 shouldReconnect=false，此时任何自动重连都必须放弃，否则
        // 会用旧 token 复活一个「当前会话」（旧账号持续在线直至 1008，事件污染新账号）。
        // 手动连接（登录/换号）isReconnect=false 不受此守卫影响。
        if (isReconnect && !shouldReconnect) return false
        // 重连 job 捕获其失败时的会话代号；若期间发生过 disconnect/换号/刷新
        // （nextSession 递增代号），该 job 已过期，即使 shouldReconnect 再次为 true 也拒绝，
        // 杜绝「旧 job 在用户重新登录后仍用旧 token 拆掉新连接」的窗口。
        if (isReconnect && reconnectSession != null && !sessionGate.isCurrent(reconnectSession)) return false
        // 空白 token 一律拒绝（登出清理顺序为 shouldReconnect→parent cancel→token 清空，
        // 此守卫回退任何晚到路径，杜绝「Bearer null」僵尸连接）。
        if (newToken.isBlank()) return false
        // 上一次 disconnect() 已 cancel 旧 parent Job，重置以便重连子协程可以重新启动
        if (!connectionParent.isActive) resetConnectionScope()
        val oldUrl = serverUrl.get()
        val oldToken = authToken.get()
        if (isConnected && oldUrl == newServerUrl && oldToken == newToken) return true
        val parametersChanged = oldUrl != newServerUrl || oldToken != newToken
        // 同参数连接正在建立时复用；换号/换 token 必须立即淘汰旧连接，不能被旧 CAS 挡住。
        if (connecting.get() && !parametersChanged) return true
        val session = sessionGate.nextSession()
        if (!isReconnect) connectionGeneration.incrementAndGet()
        val ownerGeneration = connectionGeneration.get()
        connecting.set(true)
        if (parametersChanged) {
            reconnectJob?.cancel()
            webSocket?.close(1000, "connection parameters changed")
            webSocket = null
            isConnected = false
        }

        shouldReconnect = true
        // 手动连接（登录/换号/换 token）重置重连计数器和退避延迟，避免继承旧连接的重连预算；
        // 自动重连路径（scheduleReconnect）传 isReconnect=true 不重置，否则每次重连都会把计数器
        // 清零，永远达不到 MAX_RECONNECT_ATTEMPTS，导致可恢复错误（如 DNS 抖动）无限重连耗电。
        if (!isReconnect) {
            refreshCoordinator.cancel()
            reconnectAttempts.set(0)
            reconnectDelayMs.set(INITIAL_RECONNECT_DELAY_MS)
        }
        serverUrl.set(newServerUrl)
        authToken.set(newToken)

        val request = Request.Builder()
            .url(newServerUrl)
            .addHeader("Authorization", "Bearer $newToken")
            .build()

        // 9.3xx 连接看门狗（Ideaura 式）：CONNECT_WATCHDOG_MS 内未 onOpen 即取消本次尝试，
        // 触发 onFailure → 退避重连。此前握手悬挂（半开连接）会一直占用 connecting 标志。
        connectWatchdogJob?.cancel()
        val watchdogSession = session
        connectWatchdogJob = scope.launch {
            kotlinx.coroutines.delay(CONNECT_WATCHDOG_MS)
            if (!isConnected && sessionGate.isCurrent(watchdogSession) && shouldReconnect) {
                android.util.Log.w("WebSocketClient", "connect watchdog: not open after ${CONNECT_WATCHDOG_MS}ms, cancelling attempt")
                runCatching { webSocket?.cancel() }
            }
        }

        try {
            webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                // 防止 disconnect 后 WS 才回 onOpen 造成的悬挂
                if (!sessionGate.isCurrent(session) || !shouldReconnect) {
                    webSocket.close(1000, "superseded")
                    return
                }
                isConnected = true
                connecting.set(false)
                lastTrafficAt.set(System.currentTimeMillis())
                reconnectDelayMs.set(INITIAL_RECONNECT_DELAY_MS)
                // 不再在 onOpen 立即重置重连计数，「连接建立后立即被关闭」的循环
                // （服务端重启、握手成功即 1006/1011）会让 20 次上限永远达不到，退避封顶后
                // 无限重连耗电。改为连接稳定存活 30s 后才重置，异常循环仍受上限约束。
                val openedSession = session
                eventScope.launch {
                    kotlinx.coroutines.delay(30_000L)
                    if (isConnected && sessionGate.isCurrent(openedSession)) {
                        reconnectAttempts.set(0)
                    }
                }
                reconnectJob?.cancel()
                refreshCoordinator.resetBackoff()
                // 连接看门狗完成使命；启动应用层心跳（Ideaura 式保活）
                connectWatchdogJob?.cancel()
                startHeartbeat(session)
                postEvent(WebSocketEvent.Connected(true), ownerGeneration)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (!sessionGate.isCurrent(session)) return
                // 任何到达的帧都证明连接存活（含 PONG）
                lastTrafficAt.set(System.currentTimeMillis())
                try {
                    val wsMsg = json.decodeFromString<WsMessage>(text)
                    handleWsMessage(wsMsg, ownerGeneration)
                } catch (e: Exception) {
                    emitError(WebSocketErrorKind.ENVELOPE_PARSE, e, ownerGeneration)
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                if (!sessionGate.isCurrent(session)) return
                isConnected = false
                connecting.set(false)
                postEvent(WebSocketEvent.Disconnected, ownerGeneration)
                // 1008 POLICY：封禁/登出/密码修改/会话失效 — 勿用旧 token 无限重连；
                // 同时立即触发登录失效流程（purge + 跳登录），避免停留在假登录态直到
                // 下一次 API 401（远端踢线/设备被删时用户应立刻感知）。
                // 例外一：reason 指明「会话已过期」（access token 到期，服务端 1008/1013 关闭）：
                // 这是可恢复状态，走刷新 token 后重连，绝不 purge 加密库。
                // 例外二（8.45 修复）：1008 但 reason 为空/无法解析，先强制刷新 token 重连一次；
                // 刷新失败才放弃（REST 401 路径会回退 purge）。原先直接 purge 会把
                // 「access token 到期但服务端只回裸 1008」误判为登录失效，强制用户重登。
                // 1008 + 「过期/token」reason：可恢复（刷新 token 后重连），不得视为登出。
                // 8.52 接入 isRecoverableExpiryReason（此前为死代码）：服务端通常用 1013 表示
                // 过期，但兼容旧实例仍发 1008 + 过期文案的情况。
                if (code == 1008 && WebSocketCloseReasonPolicy.isRecoverableExpiryReason(reason) && shouldReconnect) {
                    refreshTokenThenReconnect()
                    return
                }
                if (code == 1008 && WebSocketCloseReasonPolicy.isAuthDeathReason(reason)) {
                    shouldReconnect = false
                    runCatching {
                        com.maodouchat.network.ApiService.notifyTokenExpired(
                            com.maodouchat.network.TokenManager.getInstanceOrNull()
                                ?.getUserId().orEmpty()
                        )
                    }
                    return
                }
                if (code == 1008 && reason.isBlank() && shouldReconnect) {
                    refreshTokenThenReconnect()
                    return
                }
                // 8.52 契约审计收尾：单用户连接数超限（服务端 1008）时立即重连只会叠加
                // 连接数，用固定长退避等待其他连接释放，而非默认指数退避的立即重连
                if (code == 1008 && reason.orEmpty().contains("连接数超限") && shouldReconnect) {
                    scheduleReconnectWithBaseDelay(8_000L)
                    return
                }
                if (shouldReconnect) scheduleReconnect()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!sessionGate.isCurrent(session)) return
                isConnected = false
                connecting.set(false)
                emitError(WebSocketErrorKind.CONNECTION, t, ownerGeneration)
                postEvent(WebSocketEvent.Disconnected, ownerGeneration)
                // WS 升级请求被 HTTP 401/403 拒绝（token 失效），原先无视
                // response code 直接用旧 token 重试 20 次（约 10 分钟耗电）；改为先刷新
                // token 再重连；刷新失败则停止（REST 401 路径负责 purge）。
                if (response != null) {
                    val code = response.code
                    if (code == 401 || code == 403) {
                        if (!shouldReconnect) return
                        refreshTokenThenReconnect()
                        return
                    }
                    // 429 限流：尊重服务端 Retry-After（封顶 60s），否则退避封顶 30s 亦可
                    if (code == 429) {
                        val retryAfterMs = (response.header("Retry-After")?.toLongOrNull() ?: 30L)
                            .coerceIn(1L, 60L) * 1000L
                        if (shouldReconnect) scheduleReconnectWithBaseDelay(retryAfterMs)
                        return
                    }
                }
                // SSL certificate/handshake failures require user or server intervention.
                if (isNonRecoverableWebSocketNetworkError(t)) {
                    shouldReconnect = false
                    return
                }
                if (shouldReconnect) scheduleReconnect()
            }
        })
        } catch (e: Exception) {
            // newWebSocket 同步失败时（如 URL 非法），重置 connecting 标志并调度重连
            connecting.set(false)
            isConnected = false
            emitError(WebSocketErrorKind.CONNECTION, e, ownerGeneration)
            if (isNonRecoverableWebSocketNetworkError(e)) {
                shouldReconnect = false
            } else if (shouldReconnect) {
                scheduleReconnect()
            }
        }
        return true
    }

    /**
     * WS callback threads refresh asynchronously so OkHttp readers are never blocked.
     * Refresh failure stops reconnect unless the current account still owns a live session.
     */
    private fun refreshTokenThenReconnect() = refreshCoordinator.refreshThenReconnect()

    /**
     * Ideaura 式应用层心跳。
     * 每 HEARTBEAT_INTERVAL_MS 发一帧 PING（服务端回 PONG）；若 HEARTBEAT_DEAD_AFTER_MS
     * 内没有任何流量（含 PONG 与业务帧），判定死连接并主动取消 socket：
     * OkHttp onFailure 随即触发既有退避重连，推送链路不会"看起来连着实际已死"。
     */
    private fun startHeartbeat(session: Long) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (shouldReconnect && sessionGate.isCurrent(session)) {
                kotlinx.coroutines.delay(HEARTBEAT_INTERVAL_MS)
                if (!shouldReconnect || !sessionGate.isCurrent(session)) return@launch
                val ws = webSocket ?: return@launch
                if (!isConnected) return@launch
                val staleFor = System.currentTimeMillis() - lastTrafficAt.get()
                if (staleFor >= HEARTBEAT_DEAD_AFTER_MS) {
                    android.util.Log.w("WebSocketClient", "heartbeat: no traffic for ${staleFor}ms, closing stale connection")
                    runCatching { ws.cancel() }
                    return@launch
                }
                val ping = json.encodeToString(
                    WsMessage.serializer(),
                    WsMessage("PING", System.currentTimeMillis().toString())
                )
                runCatching { ws.send(ping) }
            }
        }
    }

    private fun scheduleReconnect() {
        if (!shouldReconnect || reconnectJob?.isActive == true) return
        // 超过快速重试预算后切换为低频保活重连（每分钟一次），不再永久停止。
        val attempt = reconnectAttempts.incrementAndGet()
        val url = serverUrl.get() ?: return
        if (attempt > MAX_FAST_RECONNECT_ATTEMPTS) {
            scheduleReconnectAt(url, RECONNECT_SLOW_INTERVAL_MS)
            return
        }
        val baseDelay = reconnectDelayMs.getAndUpdate { (it * 2).coerceAtMost(MAX_RECONNECT_DELAY_MS) }
        scheduleReconnectAt(url, baseDelay)
    }

    /** 以指定基础延迟调度重连（如 429 Retry-After），仍计入重连尝试次数。 */
    private fun scheduleReconnectWithBaseDelay(baseDelayMs: Long) {
        if (!shouldReconnect || reconnectJob?.isActive == true) return
        val attempt = reconnectAttempts.incrementAndGet()
        val url = serverUrl.get() ?: return
        if (attempt > MAX_FAST_RECONNECT_ATTEMPTS) {
            scheduleReconnectAt(url, RECONNECT_SLOW_INTERVAL_MS)
            return
        }
        scheduleReconnectAt(url, baseDelayMs.coerceAtMost(MAX_RECONNECT_DELAY_MS))
    }

    private fun scheduleReconnectAt(url: String, baseDelay: Long) {
        // 添加 ±20% jitter，防止服务器恢复时大量客户端同时重连（thundering herd）
        val jitter = (baseDelay * 0.2 * (Math.random() - 0.5) * 2).toLong()
        val delayMs = (baseDelay + jitter).coerceAtLeast(0)
        // 捕获失败时的会话代号，connect 时校验仍为当前会话（防登出/换号后旧 job 复活）
        val failedSession = sessionGate.current()
        reconnectJob = scope.launch {
            delay(delayMs)
            if (!shouldReconnect || isConnected) return@launch
            // Resolve after the delay: refresh may rotate the JWT while this job sleeps.
            // If TokenManager exists but was cleared by logout, never fall back to the old JWT.
            val tokenManager = TokenManager.getInstanceOrNull()
            var token = if (tokenManager != null) {
                tokenManager.getToken()?.takeIf(String::isNotBlank)
            } else {
                authToken.get()?.takeIf(String::isNotBlank)
            }
            // 断线关闭原因是 access token 到期时：重连前主动刷新（复用 REST 同一套 refresh 机制），
            // 避免用过期 JWT 重连被服务端再次 1008/1013 关闭（修复 15 分钟过期被强制登出的 CRITICAL）。
            // 本段已在协程内，直接挂起刷新（不再 runBlocking）。
            if (token != null && tokenManager != null) {
                val expiresAt = tokenManager.getAccessTokenExpiresAt()
                val stale = expiresAt > 0L && expiresAt <= System.currentTimeMillis() + 60_000L
                if (stale) {
                    val refreshed = try {
                        ApiService.refreshAccessTokenForCurrentSession(token)
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        null
                    }
                    if (refreshed != null && refreshed.isNotBlank()) {
                        token = refreshed
                    } else if (tokenManager.isLoggedIn()) {
                        // Offline / 5xx refresh: keep the existing JWT and retry.
                    } else {
                        shouldReconnect = false
                        return@launch
                    }
                }
            }
            if (token == null) {
                shouldReconnect = false
                return@launch
            }
            connect(url, token, isReconnect = true, reconnectSession = failedSession)
        }
    }

    override fun sendTyping(chatId: String, isTyping: Boolean): Boolean {
        val payload = json.encodeToString(TypingPayload.serializer(), TypingPayload("", chatId, isTyping))
        return send(WsMessage("TYPING", payload))
    }

    /** 前台才算在线：Activity onStart/onStop 上报，不把后台保活 WS 当成在线。 */
    override fun sendPresence(foreground: Boolean): Boolean =
        send(WsMessage(type = "PRESENCE", payload = if (foreground) "true" else "false"))

    @Synchronized
    override fun disconnect() {
        shouldReconnect = false
        sessionGate.invalidate()
        // 取消整个 parent Job 使所有重连子协程在下一挂起点退出，避免孤立协程继续调用 connect()
        connectionParent.cancel()
        refreshCoordinator.cancel()
        reconnectJob = null
        heartbeatJob?.cancel()
        heartbeatJob = null
        connectWatchdogJob?.cancel()
        connectWatchdogJob = null
        lastTrafficAt.set(0L)
        reconnectDelayMs.set(INITIAL_RECONNECT_DELAY_MS)
        reconnectAttempts.set(0)
        serverUrl.set(null)
        authToken.set(null)
        webSocket?.close(1000, "signed out")
        webSocket = null
        isConnected = false
        // 必须重置 connecting 标志，否则登出后再登录时 connect() 的 CAS 会失败
        connecting.set(false)
    }

    override fun isConnected(): Boolean = isConnected

    override fun sendRaw(text: String): Boolean {
        if (!isConnected) return false
        return webSocket?.send(text) == true
    }

    private fun send(msg: WsMessage): Boolean {
        if (!isConnected) return false
        return webSocket?.send(json.encodeToString(WsMessage.serializer(), msg)) == true
    }

    private fun handleWsMessage(wsMsg: WsMessage, connectionSession: Long) {
        fun postEvent(event: WebSocketEvent) {
            this@WebSocketTransport.postEvent(event, connectionSession)
        }
        fun emitError(kind: WebSocketErrorKind, cause: Throwable) {
            this@WebSocketTransport.emitError(kind, cause, connectionSession)
        }
        when (wsMsg.type) {
            "INBOX_AVAILABLE_V2" -> postEvent(decodeInboxAvailableV2Event(wsMsg.payload))
            "ADMIN_BROADCAST" -> {
                try {
                    val data = json.decodeFromString<AdminBroadcastPayload>(wsMsg.payload)
                    postEvent(WebSocketEvent.AdminBroadcast(data.title, data.text, data.ts))
                } catch (e: Exception) {
                    // payload may be raw json object string already
                        runCatching {
                            val o = org.json.JSONObject(wsMsg.payload)
                            postEvent(
                                WebSocketEvent.AdminBroadcast(
                                    title = o.optString("title", "System"),
                                    text = o.optString("text").takeIf { it != "null" }.orEmpty(),
                                    ts = o.optLong("ts")
                                )
                            )
                        }.onFailure { emitError(WebSocketErrorKind.MESSAGE_PARSE, e) }
                }
            }
            "POST_DELETED" ->
                runCatching { json.decodeFromString<IncomingPostDeleted>(wsMsg.payload) }
                    .onSuccess { postEvent(WebSocketEvent.PostDeleted(it.postId)) }
                    .onFailure { emitError(WebSocketErrorKind.POST_DELETE_PARSE, it) }
            "POST_COMMENTS_CHANGED" ->
                runCatching { json.decodeFromString<IncomingPostCommentsChanged>(wsMsg.payload) }
                    .onSuccess { postEvent(WebSocketEvent.PostCommentsChanged(it.postId)) }
                    .onFailure { emitError(WebSocketErrorKind.POST_COMMENTS_CHANGED_PARSE, it) }
            "STORIES_CHANGED" ->
                runCatching { json.decodeFromString<IncomingStoriesChanged>(wsMsg.payload) }
                    .onSuccess { postEvent(WebSocketEvent.StoriesChanged(it.authorId)) }
                    .onFailure { emitError(WebSocketErrorKind.STORIES_CHANGED_PARSE, it) }
            "CHAT_TOPICS_CHANGED" ->
                runCatching { json.decodeFromString<IncomingChatTopicsChanged>(wsMsg.payload) }
                    .onSuccess { postEvent(WebSocketEvent.ChatTopicsChanged(it.chatId)) }
                    .onFailure { emitError(WebSocketErrorKind.CHAT_TOPICS_CHANGED_PARSE, it) }
            "CHAT_TOPIC_READ_CHANGED" ->
                runCatching { json.decodeFromString<IncomingChatTopicReadChanged>(wsMsg.payload) }
                    .onSuccess {
                        postEvent(
                            WebSocketEvent.ChatTopicReadChanged(
                                chatId = it.chatId,
                                topicId = it.topicId,
                                lastReadMessageId = it.lastReadMessageId,
                                lastReadTimestampMs = it.lastReadTimestampMs,
                                markedUnread = it.markedUnread,
                                unreadCount = it.unreadCount,
                                firstUnreadMessageId = it.firstUnreadMessageId,
                                updatedAtMs = it.updatedAtMs,
                            ),
                        )
                    }
                    .onFailure { emitError(WebSocketErrorKind.CHAT_TOPIC_READ_CHANGED_PARSE, it) }
            "PINNED_MESSAGES_UPDATED" -> {
                try {
                    val data = json.decodeFromString<IncomingPinnedMessagesUpdated>(wsMsg.payload)
                    postEvent(
                        WebSocketEvent.PinnedMessagesUpdated(
                            chatId = data.chatId,
                            actorId = data.actorId,
                            pins = data.pins
                        )
                    )
                } catch (e: Exception) {
                    emitError(WebSocketErrorKind.PIN_PARSE, e)
                }
            }
            "DISAPPEARING_MESSAGES_UPDATED" -> {
                try {
                    val data = json.decodeFromString<IncomingDisappearingMessagesUpdated>(wsMsg.payload)
                    postEvent(
                        WebSocketEvent.DisappearingMessagesUpdated(
                            chatId = data.chatId,
                            seconds = data.seconds,
                            updatedAt = data.updatedAt
                        )
                    )
                } catch (e: Exception) {
                    emitError(WebSocketErrorKind.DISAPPEARING_PARSE, e)
                }
            }
            "USER_STATUS" -> {
                try {
                    val data = json.decodeFromString<IncomingUserStatus>(wsMsg.payload)
                    postEvent(
                        WebSocketEvent.UserOnline(
                            userId = data.userId,
                            isOnline = data.isOnline,
                            lastSeen = data.lastSeen,
                            onlineRevoked = data.onlineRevoked,
                            statusRevoked = data.statusRevoked
                        )
                    )
                } catch (e: Exception) {
                    emitError(WebSocketErrorKind.USER_STATUS_PARSE, e)
                }
            }
            "USER_TYPING" -> {
                try {
                    val data = json.decodeFromString<IncomingTyping>(wsMsg.payload)
                    postEvent(WebSocketEvent.UserTyping(data.userId, data.chatId, data.isTyping))
                } catch (e: Exception) {
                    emitError(WebSocketErrorKind.TYPING_PARSE, e)
                }
            }

            "GROUP_REVISION_CHANGED" -> {
                try {
                    val data = json.decodeFromString<IncomingGroupRevisionChanged>(wsMsg.payload)
                    postEvent(
                        WebSocketEvent.GroupRevisionChanged(
                            chatId = data.chatId,
                            memberRevision = data.memberRevision,
                            reason = data.reason,
                            actorId = data.actorId,
                            targetUserId = data.targetUserId
                        )
                    )
                } catch (e: Exception) {
                    emitError(WebSocketErrorKind.GROUP_REVISION_PARSE, e)
                }
            }

            "FRIEND_REQUEST" -> {
                try {
                    val data = json.decodeFromString<IncomingFriendRequestEvent>(wsMsg.payload)
                    postEvent(WebSocketEvent.FriendRequestUpdated(data.action, data.request))
                } catch (e: Exception) {
                    emitError(WebSocketErrorKind.FRIEND_REQUEST_PARSE, e)
                }
            }

            "GROUP_INVITE" -> {
                try {
                    val data = json.decodeFromString<IncomingGroupInviteEvent>(wsMsg.payload)
                    postEvent(WebSocketEvent.GroupInviteUpdated(data.action, data.invite))
                } catch (e: Exception) {
                    emitError(WebSocketErrorKind.FRIEND_REQUEST_PARSE, e)
                }
            }

            "GROUP_PLAY_UPDATE" -> {
                // 群玩法实时事件（签到/接龙/PK）：payload 为 {event, data} 包装，data 内含 chatId
                try {
                    val obj = json.parseToJsonElement(wsMsg.payload).jsonObject
                    val event = obj["event"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val chatId = obj["data"]?.jsonObject?.get("chatId")
                        ?.jsonPrimitive?.contentOrNull.orEmpty()
                    postEvent(WebSocketEvent.GroupPlayUpdated(chatId, event, wsMsg.payload))
                } catch (e: Exception) {
                    emitError(WebSocketErrorKind.MESSAGE_PARSE, e)
                }
            }

            "SIGNALING" -> {
                try {
                    val data = json.decodeFromString<IncomingSignaling>(wsMsg.payload)
                    postEvent(
                        WebSocketEvent.SignalingReceived(
                            data.fromUserId,
                            data.type,
                            data.payload,
                            data.callId,
                            data.groupId,
                            data.groupMemberIds,
                            data.groupInvite,
                            data.epoch,
                            data.sequence,
                            data.idempotencyKey,
                        )
                    )
                } catch (e: Exception) {
                    emitError(WebSocketErrorKind.SIGNALING_PARSE, e)
                }
            }

            "ERROR" -> {
                runCatching { json.decodeFromString<IncomingServerError>(wsMsg.payload) }
                    .onSuccess { error ->
                        postEvent(
                            WebSocketEvent.ServerError(
                                code = error.code,
                                retryAfterSeconds = error.retryAfterSeconds,
                                message = error.error,
                            )
                        )
                    }
                    .onFailure { error -> emitError(WebSocketErrorKind.ENVELOPE_PARSE, error) }
            }
        }
    }

    private fun postEvent(event: WebSocketEvent, connectionSession: Long = sessionGate.current()) {
        eventBus.post(RealtimeTransportEvent(connectionSession, event))
    }

    private fun emitError(
        kind: WebSocketErrorKind,
        cause: Throwable,
        connectionSession: Long = sessionGate.current(),
    ) {
        android.util.Log.w("WebSocketClient", "WebSocket failure: $kind", cause)
        postEvent(WebSocketEvent.Error(kind, cause.message), connectionSession)
    }
}
