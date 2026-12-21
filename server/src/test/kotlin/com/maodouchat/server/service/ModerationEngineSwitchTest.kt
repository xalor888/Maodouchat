package com.maodouchat.server.service

import com.maodouchat.server.config.AdminAccess
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.repository.Evaluation
import com.maodouchat.server.repository.ModerationRuleRepository
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * [RuntimeConfigService.KEY_CONTENT_MODERATION_ENABLED] 统一总开关语义：
 * - 总开关关 → 跳过关键词拦截与 AI 分类（即使 AI 子开关开启）直接放行；
 * - 总开关开 → 保持原有关键词先判 + AI 子开关控制行为。
 */
class ModerationEngineSwitchTest {

    private var database: Database? = null

    private class CountingAiGateway(private val responseJson: String) : AiGateway {
        override val model: String = "test-mod-model"
        val calls = AtomicInteger(0)

        override suspend fun classifyContent(
            userId: String,
            source: String,
            text: String,
        ): AiGatewayResult<String> {
            calls.incrementAndGet()
            return AiGatewayResult.Success(responseJson, model)
        }
    }

    @BeforeEach
    fun setUp() {
        database = Database.connect(
            "jdbc:h2:mem:moderation-engine-switch-${UUID.randomUUID()};DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver",
            user = "sa",
            password = "",
        )
        initDatabase()
        transaction {
            Users.insert {
                it[id] = USER_ID
                it[name] = USER_ID
                it[email] = "$USER_ID@test.local"
                it[passwordHash] = "x"
            }
        }
        AdminAccess.grantAdmin(ADMIN_ID)
        RuntimeConfigService.invalidate()
    }

    @AfterEach
    fun tearDown() {
        RuntimeConfigService.set(RuntimeConfigService.KEY_CONTENT_MODERATION_ENABLED, "true", ADMIN_ID)
        RuntimeConfigService.set(RuntimeConfigService.KEY_AI_CONTENT_MODERATION_ENABLED, "false", ADMIN_ID)
        AdminAccess.revokeAdmin(ADMIN_ID)
        database?.let(TransactionManager::closeAndUnregister)
        database = null
    }

    @Test
    fun `master switch off allows blocked keyword evaluation and skips AI gateway`() = runBlocking {
        assertTrue(RuntimeConfigService.set(RuntimeConfigService.KEY_CONTENT_MODERATION_ENABLED, "false", ADMIN_ID))
        assertTrue(RuntimeConfigService.set(RuntimeConfigService.KEY_AI_CONTENT_MODERATION_ENABLED, "true", ADMIN_ID))
        val gateway = CountingAiGateway("""{"verdict":"BLOCK","category":"spam","reason":"blocked"}""")

        val result = ModerationEngine.combine(
            userId = USER_ID,
            source = "POST",
            content = "spam content",
            keyword = Evaluation(blocked = true, action = "AUTO_DELETE", message = "blocked"),
            gateway = gateway,
            rules = ModerationRuleRepository(),
        )

        assertFalse(result.blocked)
        assertEquals(0, gateway.calls.get(), "总开关关闭时不得调用 AI 分类")
        assertTrue(result.matches.isEmpty())
    }

    @Test
    fun `master switch on preserves keyword block and AI sub-switch gating`() = runBlocking {
        assertTrue(RuntimeConfigService.isContentModerationEnabled(), "总开关默认应为开启")
        val gateway = CountingAiGateway("""{"verdict":"BLOCK","category":"scam","reason":"phish"}""")

        // AI 子开关关：关键词未拦时直接放行，不调 AI
        val aiOffResult = ModerationEngine.combine(
            userId = USER_ID,
            source = "POST",
            content = "maybe scam",
            keyword = Evaluation(blocked = false),
            gateway = gateway,
            rules = ModerationRuleRepository(),
        )
        assertFalse(aiOffResult.blocked)
        assertEquals(0, gateway.calls.get(), "AI 子开关关闭时不得调用 AI 分类")

        // AI 子开关开：关键词未拦时调 AI 并按模型结果拦截
        assertTrue(RuntimeConfigService.set(RuntimeConfigService.KEY_AI_CONTENT_MODERATION_ENABLED, "true", ADMIN_ID))
        val aiOnResult = ModerationEngine.combine(
            userId = USER_ID,
            source = "POST",
            content = "maybe scam",
            keyword = Evaluation(blocked = false),
            gateway = gateway,
            rules = ModerationRuleRepository(),
        )
        assertTrue(aiOnResult.blocked)
        assertEquals("AUTO_HOLD", aiOnResult.action)
        assertEquals(1, gateway.calls.get())
    }

    private companion object {
        const val ADMIN_ID = "mod-switch-admin"
        const val USER_ID = "mod-switch-user"
    }
}
