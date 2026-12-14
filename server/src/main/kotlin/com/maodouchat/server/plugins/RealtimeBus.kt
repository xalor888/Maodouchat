package com.maodouchat.server.plugins

/**
 * B08：实时 fanout 总线契约（等价总线）。本地实现见 [LocalRealtimeBus]；
 * 跨节点部署由 [RedisRealtimeBus]（Redis pub/sub）承担，配置 `REDIS_URL` 即启用。
 */
interface RealtimeBus {
    suspend fun publish(userId: String, message: String)
}
