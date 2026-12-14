package com.maodouchat.domain.messaging

import com.maodouchat.core.realtime.RealtimeEventDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal data class TypingKey(val chatId: String, val userId: String)

// 全局「正在输入」presence（供会话列表显示）：订阅领域 typing 事件流，
// 按 (chatId, userId) 维护输入租约，对外仍只暴露每个 chat 当前的一个输入者；
// 3s 无更新自动过期，登录用户变化时自动清空，避免跨账号串扰。
object TypingPresenceStore {
    private val defaultScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private val expiryJobs = mutableMapOf<TypingKey, Job>()
    private var collectorJob: Job? = null
    private var trackedUserId: String? = null

    private val _typingByChat = MutableStateFlow<Map<String, String>>(emptyMap())
    /** chatId -> 正在输入的对端 userId。 */
    val typingByChat: StateFlow<Map<String, String>> = _typingByChat.asStateFlow()

    fun isTyping(chatId: String): String? = _typingByChat.value[chatId]

    /**
     * 应用启动时调用一次：订阅领域 typing 事件流。
     *
     * 重复调用是幂等的：已有活跃 collector 时直接返回，避免在进程级单例上叠加订阅。
     */
    fun start(
        dispatcher: RealtimeEventDispatcher,
        currentUserId: () -> String,
        scope: CoroutineScope = defaultScope,
        timeoutMs: Long = REMOTE_TYPING_TIMEOUT_MS,
    ) {
        synchronized(lock) {
            if (collectorJob?.isActive == true) return
            collectorJob = scope.launch {
                dispatcher.typingEvents.collect { event ->
                    handleTyping(event.chatId, event.userId, event.isTyping, currentUserId, scope, timeoutMs)
                }
            }
        }
    }

    /** 登出/会话失效时清空。 */
    fun clear() {
        synchronized(lock) {
            trackedUserId = null
            expiryJobs.values.forEach(Job::cancel)
            expiryJobs.clear()
            _typingByChat.value = emptyMap()
        }
    }

    private fun handleTyping(
        chatId: String,
        userId: String,
        isTyping: Boolean,
        currentUserId: () -> String,
        scope: CoroutineScope,
        timeoutMs: Long,
    ) {
        val me = currentUserId()
        if (me.isBlank() || userId.isBlank() || userId == me || userId == "me") return
        synchronized(lock) {
            if (trackedUserId != me) {
                trackedUserId = me
                expiryJobs.values.forEach(Job::cancel)
                expiryJobs.clear()
                _typingByChat.value = emptyMap()
            }
            if (isTyping) renew(chatId, userId, scope, timeoutMs)
            else stop(chatId, userId)
        }
    }

    private fun renew(chatId: String, userId: String, scope: CoroutineScope, timeoutMs: Long) {
        val key = TypingKey(chatId, userId)
        // 一个 chat 只展示一个输入者。新 lease 会取消同 chat 的旧 lease；
        // 旧定时器即使已经越过 delay，也必须靠 Job 身份校验避免误清。
        expiryJobs.filterKeys { it.chatId == chatId }.values.forEach(Job::cancel)
        expiryJobs.keys.removeAll { it.chatId == chatId }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            delay(timeoutMs)
            val self = coroutineContext[Job] ?: return@launch
            expire(key, self)
        }
        expiryJobs[key] = job
        _typingByChat.value = _typingByChat.value + (chatId to userId)
        job.start()
    }

    private fun stop(chatId: String, userId: String) {
        expiryJobs.remove(TypingKey(chatId, userId))?.cancel()
        if (_typingByChat.value[chatId] == userId) {
            _typingByChat.value = _typingByChat.value - chatId
        }
    }

    /** Internal so tests can replay a stale timer callback deterministically. */
    internal fun expire(key: TypingKey, job: Job) {
        synchronized(lock) {
            if (expiryJobs[key] !== job) return
            expiryJobs.remove(key)
            if (_typingByChat.value[key.chatId] == key.userId) {
                _typingByChat.value = _typingByChat.value - key.chatId
            }
        }
    }
}
