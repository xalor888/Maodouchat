package com.maodouchat.server

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.plugins.configureAdminEnhanceRouting
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureDeveloperRouting
import com.maodouchat.server.plugins.configurePollRouting
import com.maodouchat.server.plugins.configureRouting
import com.maodouchat.server.plugins.configureSecretSurfaceRouting
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureSockets
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.AnnouncementRepository
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.RateLimitStatsRepository
import com.maodouchat.server.repository.SignalingRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.UserTagRepository
import com.maodouchat.server.repository.createDefaultUsers
import com.maodouchat.server.service.AiGateway
import com.maodouchat.server.service.CallInviteRateLimiter
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.application.Application
import io.ktor.server.testing.testApplication
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.jetbrains.exposed.sql.Database

/**
 * 服务端 AI 读范围门禁（第 12 轮）。
 *
 * 结论先行：服务端**没有** AI 会话读取接口。聊天推理早已下放到客户端自配模型，
 * `/api/ai/` 前缀（含 settings / summary-sync / semantic-search / audit）全部 404，
 * `/v1/mcp` 也从未落地。服务端仅剩 `AiGateway.classifyContent`，调用方只有
 * 动态/评论审核（`ModerationEngine`），看不到聊天消息。
 *
 * 这两条断言就是防回潮：以后谁把 AI 会话读接口或 MCP 端点加回服务端，测试先红。
 */
class AiServerReadSurfaceGateTest {

    private object NoopAiGateway : AiGateway {
        override val model: String = "noop"
    }

    private fun Application.moduleUnderTest() {
        System.setProperty(
            "DATABASE_URL",
            "jdbc:h2:mem:ai-read-surface-${kotlin.random.Random.nextInt(1_000_000)}-${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1"
        )
        System.setProperty("DATABASE_DRIVER", "org.h2.Driver")
        System.setProperty("JWT_SECRET", "test-secret-12345678901234567890")
        System.setProperty("SEED_DEMO_USERS", "true")
        System.setProperty("AUTH_RATE_LIMIT_PER_MINUTE", "1000")
        Database.connect(ServerConfig.databaseUrl, driver = ServerConfig.databaseDriver)
        initDatabase()
        val userRepo = UserRepository()
        userRepo.createDefaultUsers()
        configureAuthentication()
        configureSerialization()
        configureStatusPages()
        val signalingRepo = SignalingRepository()
        val callInviteRateLimiter = CallInviteRateLimiter()
        configureSockets(userRepo, signalingRepo = signalingRepo, callInviteRateLimiter = callInviteRateLimiter)
        configureRouting(
            userRepo,
            PostRepository(),
            NoopAiGateway,
            signalingRepo = signalingRepo,
            callInviteRateLimiter = callInviteRateLimiter,
        )
        configurePollRouting()
        configureDeveloperRouting()
        configureAdminEnhanceRouting(
            announcementRepo = AnnouncementRepository(),
            userTagRepo = UserTagRepository(),
            rateLimitStatsRepo = RateLimitStatsRepository(),
        )
        configureSecretSurfaceRouting(userRepo = userRepo)
    }

    @Test
    fun `server exposes no AI chat read surface and no mcp endpoint`() = testApplication {
        application { moduleUnderTest() }

        val paths = listOf(
            "/v1/mcp",
            "/v1/mcp/tools",
            "/api/ai/settings",
            "/api/ai/chat",
            "/api/ai/read",
            "/api/ai/history",
            "/api/ai/audit",
            "/api/ai/semantic-search",
            "/api/ai/global-semantic-search",
            "/api/ai/summary-sync",
            "/api/ai/group-assistant",
        )
        for (path in paths) {
            assertEquals(HttpStatusCode.NotFound, client.get(path).status, "GET $path")
            val posted = client.post(path) {
                contentType(ContentType.Application.Json)
                setBody("""{"text":"hello"}""")
            }
            assertEquals(HttpStatusCode.NotFound, posted.status, "POST $path ${posted.bodyAsText()}")
        }
    }

    @Test
    fun `server source never regrows AI chat reads or mcp routes`() {
        val serverMain = run {
            var dir: File? = File("").absoluteFile
            while (dir != null && !File(dir, "settings.gradle.kts").exists()) dir = dir.parentFile
            File(checkNotNull(dir), "server/src/main/kotlin")
        }
        val files = serverMain.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        val forbiddenRouteFragments = listOf("\"/v1/mcp", "\"/api/ai/")
        val offenders = files.filter { file ->
            val text = file.readText()
            forbiddenRouteFragments.any { text.contains(it) }
        }.map { it.relativeTo(serverMain).invariantSeparatorsPath }
        assertTrue(offenders.isEmpty(), "服务端重新出现 AI 会话读/MCP 路由：$offenders")

        // 服务端 AI 网关只服务动态/评论审核；聊天内容不得进入 classifyContent。
        val allowedClassifyCallers = setOf(
            "com/maodouchat/server/plugins/SocialPostPublishRoutes.kt",
            "com/maodouchat/server/plugins/SocialPostManageRoutes.kt",
            "com/maodouchat/server/plugins/SocialPostCommentContentRoutes.kt",
        )
        val classifyOffenders = files.filter { file ->
            file.readText().contains("ModerationEngine.combine(") &&
                file.relativeTo(serverMain).invariantSeparatorsPath !in allowedClassifyCallers
        }.map { it.relativeTo(serverMain).invariantSeparatorsPath }
        assertTrue(classifyOffenders.isEmpty(), "聊天/非动态路由接入了 AI 内容审核：$classifyOffenders")
    }
}
