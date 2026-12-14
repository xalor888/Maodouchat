package com.maodouchat.server.plugins

import io.ktor.websocket.CloseReason
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import kotlinx.coroutines.CancellationException

/**
 * B08：单进程实时总线实现。向 [userId] 的全部活跃 session 发送文本帧，失败 session
 * 按死连接清理（锁 + 限时发送见 [sendSafe]）。
 *
 * 配置了 `REDIS_URL` 时，进程级后端由 [useBackend] 切到 [RedisRealtimeBus]；所有既有
 * 调用点仍调用本对象，publish 会转发到 Redis。Redis 订阅端只调用 [deliverToLocalSessions]，
 * 避免「收到广播后再 publish」造成回环。
 */
object LocalRealtimeBus : RealtimeBus {
    @Volatile
    private var distributedBackend: RealtimeBus? = null

    /** 安装/卸载进程级跨节点后端；null 表示恢复单机本地投递（默认）。 */
    fun useBackend(backend: RealtimeBus?) {
        require(backend !== this) { "LocalRealtimeBus cannot be its own distributed backend" }
        distributedBackend = backend
    }

    override suspend fun publish(userId: String, message: String) {
        val backend = distributedBackend
        if (backend != null) {
            backend.publish(userId, message)
            return
        }
        deliverToLocalSessions(userId, message)
    }

    /** 仅投递到本节点注册的 WebSocket 会话；Redis 订阅端必须走这里而不是 [publish]。 */
    internal suspend fun deliverToLocalSessions(userId: String, message: String) {
        val sessions = ConnectionRegistry.onlineUsers[userId] ?: return
        val failedSessions = mutableListOf<WebSocketSession>()
        sessions.forEach { session ->
            try {
                sendSafe(session, message)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failedSessions.add(session)
            }
        }
        failedSessions.forEach { session ->
            try {
                session.close(CloseReason(CloseReason.Codes.GOING_AWAY, "send failed"))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
            ConnectionRegistry.sessionAccessJtis.remove(session)
            ConnectionRegistry.sessionAuthSessionIds.remove(session)
            ConnectionRegistry.removeSessionSendLock(session)
            sessions.remove(session)
        }
        // 用 compute 原子地检查并移除空列表，避免 check-then-remove 竞态。
        ConnectionRegistry.onlineUsers.compute(userId) { _, existing ->
            if (existing === sessions && sessions.isEmpty()) null else existing
        }
    }
}
