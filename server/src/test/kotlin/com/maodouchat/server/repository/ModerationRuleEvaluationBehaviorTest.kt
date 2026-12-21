package com.maodouchat.server.repository

import com.maodouchat.server.config.AdminAccess
import com.maodouchat.server.db.ModerationRules
import com.maodouchat.server.db.RiskEvents
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.service.RuntimeConfigService
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 第 21 轮审核规则评估行为快照：命中/不命中、scope 过滤、频率升级、风险事件落库。
 * 切到 `suspend` + `serverTransaction` 前后断言不变。
 */
class ModerationRuleEvaluationBehaviorTest {

    private var database: Database? = null
    private val repository = ModerationRuleRepository()

    private fun setupDatabase() {
        database = Database.connect(
            "jdbc:h2:mem:moderation-eval-${UUID.randomUUID()}?;DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver",
            user = "sa",
            password = "",
        )
        initDatabase()
        transaction {
            Users.insert {
                it[id] = USER
                it[name] = USER
                it[email] = "$USER@test.local"
                it[passwordHash] = "x"
            }
        }
    }

    @AfterEach
    fun closeDatabase() {
        database?.let(TransactionManager::closeAndUnregister)
        database = null
    }

    private fun insertRule(
        id: String,
        scope: String = "ALL",
        matchType: String = "KEYWORD",
        pattern: String = "needle",
        action: String = "AUTO_DELETE",
        hitThreshold: Int = 0,
        windowMs: Long = 0,
        escalationAction: String? = null,
        priority: Int = 100,
    ) {
        transaction {
            ModerationRules.insert {
                it[ModerationRules.id] = id
                it[ModerationRules.name] = id
                it[ModerationRules.scope] = scope
                it[ModerationRules.matchType] = matchType
                it[ModerationRules.pattern] = pattern
                it[ModerationRules.action] = action
                it[ModerationRules.hitThreshold] = hitThreshold
                it[ModerationRules.windowMs] = windowMs
                it[ModerationRules.escalationAction] = escalationAction
                it[ModerationRules.priority] = priority
                it[ModerationRules.enabled] = true
            }
        }
    }

    @Test
    fun `keyword hit blocks and miss passes with the same rule set`() = runBlocking {
        setupDatabase()
        insertRule("kw", pattern = "needle")

        val hit = repository.evaluate(USER, "POST", "contains a NEEDLE here")
        assertTrue(hit.blocked)
        assertEquals("AUTO_DELETE", hit.action)
        assertEquals("needle", hit.matches.single().matched)
        assertTrue(hit.matches.single().eventId != null, "命中必须落一条 risk_events")

        val miss = repository.evaluate(USER, "POST", "ordinary text")
        assertFalse(miss.blocked)
        assertNull(miss.action)
        assertEquals(emptyList(), miss.matches)
    }

    @Test
    fun `scope filter only evaluates rules for the request source`() = runBlocking {
        setupDatabase()
        insertRule("post-only", scope = "POST", pattern = "needle")

        assertTrue(repository.evaluate(USER, "POST", "needle").blocked)
        assertFalse(repository.evaluate(USER, "COMMENT", "needle").blocked, "POST 规则不得命中评论")
    }

    @Test
    fun `frequency rule observes then escalates at double threshold`() = runBlocking {
        setupDatabase()
        insertRule(
            "freq",
            matchType = "FREQUENCY",
            pattern = "",
            action = "WARN_MOD",
            hitThreshold = 1,
            windowMs = 60_000L,
            escalationAction = "AUTO_DELETE",
            priority = 10,
        )

        val observed = repository.evaluate(USER, "COMMENT", "hello")
        // 命中阈值 1 时首次已是真实命中，但 FREQUENCY 的 OBSERVED 路由不返回 match
        assertTrue(observed.matches.isNotEmpty())
        assertEquals("WARN_MOD", observed.action)
        assertFalse(observed.blocked)

        val second = repository.evaluate(USER, "COMMENT", "hello")
        assertEquals("AUTO_DELETE", second.action, "达到 2 倍阈值触发升级动作")
        assertTrue(second.blocked)
        assertEquals(1, second.matches.size)

        transaction {
            val actions = RiskEvents.selectAll()
                .where { RiskEvents.ruleId eq "freq" }
                .map { it[RiskEvents.action] }
            assertEquals(listOf("WARN_MOD", "AUTO_DELETE"), actions)
        }
    }

    @Test
    fun `disabled rule is ignored`() = runBlocking {
        setupDatabase()
        insertRule("off", pattern = "needle")
        transaction {
            ModerationRules.update({ ModerationRules.id eq "off" }) { stmt -> stmt[ModerationRules.enabled] = false }
        }
        assertFalse(repository.evaluate(USER, "POST", "needle").blocked)
    }

    @Test
    fun `master switch off skips keyword rules and writes no risk events`() = runBlocking {
        setupDatabase()
        insertRule("kw-master-off", pattern = "needle")
        AdminAccess.grantAdmin(ADMIN)
        try {
            RuntimeConfigService.invalidate()
            assertTrue(RuntimeConfigService.set(RuntimeConfigService.KEY_CONTENT_MODERATION_ENABLED, "false", ADMIN))

            val result = repository.evaluate(USER, "POST", "contains a NEEDLE here")
            assertFalse(result.blocked)
            assertNull(result.action)
            assertEquals(emptyList(), result.matches)
            transaction {
                assertEquals(0L, RiskEvents.selectAll().where { RiskEvents.ruleId eq "kw-master-off" }.count())
            }
        } finally {
            RuntimeConfigService.set(RuntimeConfigService.KEY_CONTENT_MODERATION_ENABLED, "true", ADMIN)
            AdminAccess.revokeAdmin(ADMIN)
        }
    }

    private companion object {
        const val USER = "mod-user"
        const val ADMIN = "mod-eval-admin"
    }
}
