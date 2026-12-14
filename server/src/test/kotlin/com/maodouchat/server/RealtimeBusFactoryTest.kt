package com.maodouchat.server

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.plugins.LocalRealtimeBus
import com.maodouchat.server.plugins.RealtimeBus
import com.maodouchat.server.plugins.RealtimeBusFactory
import com.maodouchat.server.plugins.RedisRealtimeBus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking

/**
 * REDIS_URL 选择逻辑：空值必须保持单机 LocalRealtimeBus，配置后才构造 Redis 后端。
 * 真正跨节点收发的证据在 @Tag("redis") 的 [RedisRealtimeBusTest] 里。
 */
class RealtimeBusFactoryTest {

    @Test
    fun `blank redis url keeps the local realtime bus`() {
        assertNull(RealtimeBusFactory.create(""))
        assertNull(RealtimeBusFactory.create("   "))
    }

    @Test
    fun `redis url selects the redis backend and default channel stays aligned with config`() {
        val bus = RealtimeBusFactory.create("redis://127.0.0.1:1/0")
        assertNotNull(bus)
        try {
            assertEquals(ServerConfig.DEFAULT_REDIS_REALTIME_CHANNEL, bus.channel)
            assertEquals(RedisRealtimeBus.DEFAULT_CHANNEL, ServerConfig.DEFAULT_REDIS_REALTIME_CHANNEL)
        } finally {
            bus.close()
        }
    }

    @Test
    fun `local bus forwards publishes to the installed backend and restores local mode`() = runBlocking {
        val delivered = mutableListOf<Pair<String, String>>()
        val fake = object : RealtimeBus {
            override suspend fun publish(userId: String, message: String) {
                delivered += userId to message
            }
        }
        LocalRealtimeBus.useBackend(fake)
        try {
            LocalRealtimeBus.publish("u1", "hello")
        } finally {
            LocalRealtimeBus.useBackend(null)
        }
        assertEquals(listOf("u1" to "hello"), delivered)

        // 恢复后没有 Redis 后端也必须是本地路径：离线用户不会抛错。
        LocalRealtimeBus.publish("offline-user", "ignored")
    }
}
