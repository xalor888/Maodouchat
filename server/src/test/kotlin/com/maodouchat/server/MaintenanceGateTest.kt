package com.maodouchat.server

import com.maodouchat.server.plugins.MaintenanceGate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 维护模式的全局写拦截。
 *
 * 背景：`maintenance_mode` 开关此前只有 18 处路由自己检查，而全仓有 143 条写路由——
 * 打开维护模式后发动态/建会话/加好友照样成功，"停写"承诺不成立。
 */
class MaintenanceGateTest {

    @Test
    fun `writes are blocked when maintenance is on`() {
        listOf(
            "POST" to "/api/posts",
            "POST" to "/api/chats",
            "POST" to "/api/chats/c1/messages",
            "POST" to "/api/friends/requests",
            "PUT" to "/api/channels/c1/posts/p1/comments/x",
            "DELETE" to "/api/chats/c1/messages/m1",
            "PATCH" to "/api/users/me",
        ).forEach { (method, path) ->
            assertTrue(MaintenanceGate.shouldBlock(method, path, maintenanceOn = { true }), "$method $path 应被拦")
        }
    }

    @Test
    fun `reads are never blocked`() {
        assertFalse(MaintenanceGate.shouldBlock("GET", "/api/chats", maintenanceOn = { true }))
        assertFalse(MaintenanceGate.shouldBlock("HEAD", "/api/status", maintenanceOn = { true }))
    }

    @Test
    fun `admin auth health internal and federation writes stay open`() {
        listOf(
            "/api/admin/settings",
            "/admin/settings",
            "/api/auth/login",
            "/api/auth/oidc/callback",
            "/api/internal/app-update",
        ).forEach { path ->
            assertFalse(
                MaintenanceGate.shouldBlock("POST", path, maintenanceOn = { true }),
                "$path 必须放行——否则运维无法关掉维护模式/无法登录/探活失败",
            )
        }
    }

    @Test
    fun `nothing is blocked when maintenance is off`() {
        listOf("POST", "PUT", "PATCH", "DELETE").forEach { method ->
            assertFalse(MaintenanceGate.shouldBlock(method, "/api/posts", maintenanceOn = { false }))
        }
    }

    @Test
    fun `non api paths are out of scope`() {
        // `/health`、`/ap/` 与静态资源都不在拦截范围内——不是靠放行清单，
        // 而是根本不进入判定（第一道前缀检查就放走）。这里把它们钉住，
        // 以免将来有人"简化"成 `path !in ALLOW` 时把它们误拦。
        listOf("/assets/app.js", "/health/ready", "/ap/channels/x/inbox").forEach { path ->
            assertFalse(MaintenanceGate.shouldBlock("POST", path, maintenanceOn = { true }), "$path 不在拦截范围")
        }
    }

    @Test
    fun `allowlisted prefix matches both bare and nested paths`() {
        // `/api/admin` 本身与 `/api/admin/settings` 都必须放行——早先前缀带结尾斜杠时裸路径会被拦。
        assertFalse(MaintenanceGate.shouldBlock("POST", "/api/admin", maintenanceOn = { true }))
        assertFalse(MaintenanceGate.shouldBlock("POST", "/api/admin/settings", maintenanceOn = { true }))
        assertFalse(MaintenanceGate.shouldBlock("POST", "/health", maintenanceOn = { true }))
        assertFalse(MaintenanceGate.shouldBlock("POST", "/health/ready", maintenanceOn = { true }))
    }

    @Test
    fun `prefix matching does not leak to lookalike paths`() {
        // `/api/administrator` 不是 `/api/admin` 的子路径，必须被拦。
        assertTrue(
            MaintenanceGate.shouldBlock("POST", "/api/administrator", maintenanceOn = { true }),
            "裸 startsWith 会把 /api/administrator 误放行——必须按 / 分段匹配",
        )
        assertTrue(MaintenanceGate.shouldBlock("POST", "/api/authx", maintenanceOn = { true }))
    }

    @Test
    fun `maintenance flag is not consulted for reads or non-api paths`() {
        var reads = 0
        val probe = { reads++; true }
        assertFalse(MaintenanceGate.shouldBlock("GET", "/api/posts", probe))
        assertFalse(MaintenanceGate.shouldBlock("POST", "/assets/app.js", probe))
        assertEquals(0, reads, "非写请求/非 API 路径不该去读运行时配置——那是全站热路径")
        assertTrue(MaintenanceGate.shouldBlock("POST", "/api/posts", probe))
        assertEquals(1, reads)
    }
}
