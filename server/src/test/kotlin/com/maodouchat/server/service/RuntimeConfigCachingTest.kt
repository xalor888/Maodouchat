package com.maodouchat.server.service

import com.maodouchat.server.config.AdminAccess
import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.initDatabase
import org.jetbrains.exposed.sql.Database
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * 运行时配置热路径缓存（回归守卫）。
 *
 * 限流插件每请求都会读 `ip_blocklist`，未命中运行时覆盖时会回落到 registry 默认值。
 * 此前 `defaults()` 每次 `associate` 重建全量 map、`ipBlocklist()` 每次 split/trim/toSet，
 * JFR 里 `HashMap.putVal` 9% + `RuntimeConfigService.defaults` 8.7% 都来自这里。
 *
 * 这里钉住「同样的输入只构建一次」，同时保留内容正确性断言。
 */
class RuntimeConfigCachingTest {

    @BeforeTest
    fun setUp() {
        System.setProperty("DATABASE_URL", "jdbc:h2:mem:runtime-config-cache-${UUID.randomUUID()};DB_CLOSE_DELAY=-1")
        System.setProperty("DATABASE_DRIVER", "org.h2.Driver")
        Database.connect(ServerConfig.databaseUrl, driver = ServerConfig.databaseDriver)
        initDatabase()
        AdminAccess.grantAdmin("u1")
    }

    @AfterTest
    fun tearDown() {
        // AdminAccess.dynamicAdmins 是进程级集合：不撤销会污染同 JVM 里其他判权用例。
        AdminAccess.revokeAdmin("u1")
    }

    @Test
    fun `default values are built once and match the registry`() {
        val first = RuntimeConfigService.defaults()
        val second = RuntimeConfigService.defaults()

        assertSame(first, second, "defaults() 每次调用都必须返回同一个已构建的 map")
        assertEquals(
            RuntimeSettingsRegistry.specs.associate { it.key to it.default },
            first,
            "缓存不得改变默认值内容",
        )
    }

    @Test
    fun `parsed ip blocklist is reused until the raw value changes`() {
        assertTrue(
            RuntimeConfigService.set(RuntimeConfigService.KEY_IP_BLOCKLIST, "10.0.0.1, 192.168.1.5", "u1"),
            "测试前置：写入非空封禁名单",
        )
        try {
            val first = RuntimeConfigService.ipBlocklist()
            val second = RuntimeConfigService.ipBlocklist()

            assertEquals(setOf("10.0.0.1", "192.168.1.5"), first)
            assertSame(first, second, "原始配置未变时必须复用解析结果")
        } finally {
            RuntimeConfigService.set(RuntimeConfigService.KEY_IP_BLOCKLIST, "", "u1")
        }
    }
}
