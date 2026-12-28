package com.maodouchat.server

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureRouting
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.service.CallInviteRateLimiter
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.SignalingRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.createDefaultUsers
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.testing.testApplication
import org.jetbrains.exposed.sql.Database as ExposedDatabase
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * `SERVER_PROFILE=lite` 的**路由面契约**：lite 到底关了什么、留了什么。
 *
 * 为什么需要它：`deploy/docker-compose.lite.yml` 对用户承诺「关闭管理后台/开发者/机器人，
 * 仅保留核心 IM/E2EE/频道/隐私/OIDC/附件」。这条承诺此前**只靠人读代码判断**，
 * 没有任何测试钉住——而 `Routing.kt` 里有四处 `if (ServerConfig.isFullProfile)`，
 * 加错一处（把用户功能塞进去，或把管理面漏出来）不会有任何测试变红。
 *
 * 本用例**只用 `configureRouting`**，刻意不复用 `ServerAuthzMatrixSupport`——那里的测试装配
 * 在 gate 之外额外注册了 admin/developer 路由，会让"lite 关掉管理面"的断言变得没有意义。
 */
class LiteProfileSurfaceTest {

    private fun Application.moduleUnderTest() {
        System.setProperty(
            "DATABASE_URL",
            "jdbc:h2:mem:lite-profile-${AtomicInteger().incrementAndGet()}-${Random.nextInt(1_000_000)}" +
                ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        )
        System.setProperty("DATABASE_DRIVER", "org.h2.Driver")
        System.setProperty("JWT_SECRET", "test-secret-12345678901234567890")
        System.setProperty("SEED_DEMO_USERS", "true")
        System.setProperty("AUTH_RATE_LIMIT_PER_MINUTE", "1000")
        ExposedDatabase.connect(ServerConfig.databaseUrl, driver = ServerConfig.databaseDriver)
        initDatabase()
        UserRepository().createDefaultUsers()
        configureAuthentication()
        configureSerialization()
        configureStatusPages()
        configureRouting(
            UserRepository(),
            PostRepository(),
            FakeAiGateway(),
            signalingRepo = SignalingRepository(),
            callInviteRateLimiter = CallInviteRateLimiter(),
        )
    }

    private suspend fun io.ktor.client.HttpClient.code(path: String): HttpStatusCode =
        get(path).status

    @Test
    fun `lite profile closes admin developer and bot surfaces but keeps core api`() = testApplication {
        System.setProperty("SERVER_PROFILE", "lite")
        try {
            application { moduleUnderTest() }
            // 核心面仍在
            assertEquals(HttpStatusCode.OK, client.code("/api/health"), "lite 必须保留核心健康检查")
            // 管理面 / 开发者面 / 机器人面：路由**不存在**（404），而不是"存在但 401"
            listOf("/admin/stats", "/admin", "/api/bot/health").forEach { path ->
                assertEquals(
                    HttpStatusCode.NotFound,
                    client.code(path),
                    "lite 档 $path 应为 404（路由不注册）；若是 401 说明管理/机器人路由面在 lite 下仍被注册",
                )
            }
            // **能力位**：`/api/server/info` 必须如实告诉客户端 lite 档没有 bots/developer/admin，
            // 否则客户端只能"无条件渲染入口 + 用户点进去 404"（Round 310 记录的落差）。
            val info = client.get("/api/server/info").bodyAsText()
            val features = kotlinx.serialization.json.Json.parseToJsonElement(info)
                .let { it as kotlinx.serialization.json.JsonObject }["features"]!!
                .let { it as kotlinx.serialization.json.JsonObject }
            assertEquals(
                "false",
                features["bots"]!!.toString(),
                "lite 档必须是 features.bots=false，实际：$info",
            )
            assertEquals("false", features["developer"]!!.toString(), "lite 档 features.developer 应为 false：$info")
            assertEquals("false", features["admin"]!!.toString(), "lite 档 features.admin 应为 false：$info")

            // 频道讨论群 / 评论是**用户功能**，lite 档必须保留（compose 承诺"仅保留核心 IM/E2EE/频道/…"）。
            // 断言"路由存在"用 401（需登录）而不是 404：404 说明根本没注册。
            assertEquals(
                HttpStatusCode.Unauthorized,
                client.code("/api/channels/ch_x/posts/p_x/comments"),
                "lite 档必须注册频道评论路由（未登录应为 401；404 说明被 isFullProfile 误裁掉）",
            )
            assertEquals(
                HttpStatusCode.Unauthorized,
                client.code("/api/channels/ch_x/publisher-settings"),
                "lite profile must register channel publisher settings routes",
            )
            assertEquals(
                HttpStatusCode.Unauthorized,
                client.code("/api/channels/ch_x/statistics"),
                "lite profile must register channel statistics routes",
            )
            assertEquals(
                HttpStatusCode.Unauthorized,
                client.code("/api/stories"),
                "lite 档必须注册动态路由（未登录应为 401）",
            )
            assertEquals(
                HttpStatusCode.Unauthorized,
                client.code("/api/chats/ch_x/topics"),
                "lite 档必须注册群聊话题路由（未登录应为 401）",
            )
        } finally {
            System.clearProperty("SERVER_PROFILE")
        }
    }

    @Test
    fun `full profile registers the admin surface`() = testApplication {
        System.setProperty("SERVER_PROFILE", "full")
        try {
            application { moduleUnderTest() }
            assertEquals(HttpStatusCode.OK, client.code("/api/health"), "full 档核心健康检查必须在")
            val info = client.get("/api/server/info").bodyAsText()
            assertTrue(
                info.contains("\"bots\":true"),
                "full 档 features.bots 必须是 true（否则客户端会误隐藏机器人入口）：$info",
            )
            // full 档下 /admin 是真实注册的路由：未登录时不得是 404（说明路由确实注册了）
            val admin = client.code("/admin")
            assertEquals(
                false,
                admin == HttpStatusCode.NotFound,
                "full 档 /admin 不应是 404（说明管理面没注册）；实际 $admin",
            )
        } finally {
            System.clearProperty("SERVER_PROFILE")
        }
    }
}
