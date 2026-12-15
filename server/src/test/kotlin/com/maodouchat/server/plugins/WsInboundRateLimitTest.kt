package com.maodouchat.server.plugins

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WsInboundRateLimitTest {

    @Test
    fun `ping and presence over per-minute threshold are rate limited`() {
        val limiter = BoundedRateLimiter()
        val limit = WS_INBOUND_CONTROL_LIMIT_PER_MINUTE

        repeat(limit) { i ->
            assertTrue(allowWsControlFrame(limiter, "u1", "PING"), "阈值内第 $i 次 PING 应放行")
        }
        assertFalse(allowWsControlFrame(limiter, "u1", "PING"), "第 limit+1 次 PING 必须限流")

        repeat(limit) { i ->
            assertTrue(allowWsControlFrame(limiter, "u1", "PRESENCE"), "阈值内第 $i 次 PRESENCE 应放行")
        }
        assertFalse(allowWsControlFrame(limiter, "u1", "PRESENCE"), "第 limit+1 次 PRESENCE 必须限流")
        assertTrue(allowWsControlFrame(limiter, "u2", "PING"), "限流按用户隔离")
    }
}
