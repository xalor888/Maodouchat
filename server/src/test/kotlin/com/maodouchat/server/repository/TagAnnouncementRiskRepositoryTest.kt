package com.maodouchat.server.repository

import com.maodouchat.server.db.AnnouncementAcks
import com.maodouchat.server.db.RiskEvents
import com.maodouchat.server.db.SystemAnnouncements
import com.maodouchat.server.db.UserTagAssignments
import com.maodouchat.server.db.UserTags
import com.maodouchat.server.db.Users
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 行为安全网：`AnnouncementAcks` / `UserTagAssignment` / `ModerationRiskEvents` 从阻塞
 * `transaction {}` 切到 `serverTransaction`（Dispatchers.IO + 显式绑定库）后，
 * 相同输入必须给出相同输出。
 *
 * 断言全部走仓储公开 API，覆盖路由实际依赖的返回值语义：可见性窗口/受众、
 * 幂等 upsert、分页搜索结果、打标幂等与摘标、风控联动的风险级别筛选、
 * 事件确认与引用挂接。
 */
class TagAnnouncementRiskRepositoryTest {

    private lateinit var database: Database
    private val announcementRepo = AnnouncementRepository()
    private val tagRepo = UserTagRepository()
    private val moderationRepo = ModerationRuleRepository()

    @BeforeTest
    fun setUp() {
        val dbUrl = "jdbc:h2:mem:tag-ann-risk-${UUID.randomUUID()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        database = Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        com.maodouchat.server.db.initDatabase()
        transaction(database) {
            listOf("u1", "u2", "u3").forEach { id ->
                Users.insert {
                    it[Users.id] = id
                    it[Users.name] = "name-$id"
                    it[Users.email] = "$id@example.test"
                    it[Users.passwordHash] = "x"
                }
            }
        }
    }

    @AfterTest
    fun tearDown() {
        TransactionManager.closeAndUnregister(database)
    }

    // ---------------- 公告已读 ----------------

    @Test
    fun `ack is idempotent and counted once`() = runBlocking {
        val announcementId = insertAnnouncement(audience = "ALL")
        assertEquals(0L, announcementRepo.ackedCount(announcementId))

        announcementRepo.markAcked(announcementId, "u1", ackedAt = 1_000L)
        announcementRepo.markAcked(announcementId, "u1", ackedAt = 2_000L)

        assertEquals(1L, announcementRepo.ackedCount(announcementId), "重复 ack 不得重复计数")
        assertEquals(setOf(announcementId), announcementRepo.ackedAnnouncementIds("u1"))
        assertEquals(emptySet(), announcementRepo.ackedAnnouncementIds("u2"))

        val ackedAt = transaction(database) {
            AnnouncementAcks.selectAll().where { AnnouncementAcks.userId eq "u1" }.single()[AnnouncementAcks.ackedAt]
        }
        assertEquals(2_000L, ackedAt, "upsert 覆盖时间戳，与切换前一致")
    }

    @Test
    fun `ack visibility follows status window and audience`() = runBlocking {
        val now = 5_000_000L
        val all = insertAnnouncement(audience = "ALL")
        val tagged = insertAnnouncement(audience = "TAGGED", targetTagId = "tag-risk", status = "ACTIVE", startsAt = now - 1_000, expiresAt = now + 1_000)
        val draft = insertAnnouncement(audience = "ALL", status = "DRAFT")
        val expired = insertAnnouncement(audience = "ALL", status = "ACTIVE", startsAt = now - 10_000, expiresAt = now - 5_000)

        assertTrue(announcementRepo.isAckVisibleToUser(all, "u1", now, emptySet()))
        assertTrue(announcementRepo.isAckVisibleToUser(tagged, "u1", now, setOf("tag-risk")))
        assertFalse(announcementRepo.isAckVisibleToUser(tagged, "u1", now, setOf("other")))
        assertFalse(announcementRepo.isAckVisibleToUser(draft, "u1", now, emptySet()))
        assertFalse(announcementRepo.isAckVisibleToUser(expired, "u1", now, emptySet()))
        assertFalse(announcementRepo.isAckVisibleToUser("missing", "u1", now, emptySet()))
    }

    // ---------------- 用户标签赋值 ----------------

    @Test
    fun `assign tags is idempotent and detach removes exactly one pair`() = runBlocking {
        val risky = insertTag("risky", "HIGH")
        val plain = insertTag("plain", "LOW")

        val first = tagRepo.assignTags("u1", listOf(risky, plain, risky), "manual", "admin")
        assertNotNull(first)
        assertEquals(2, first.size, "重复 tagId 去重后写入两行")

        val second = tagRepo.assignTags("u1", listOf(risky), "MANUAL", "admin")
        assertEquals(2, second?.size, "已存在的赋值不新增")

        assertEquals(listOf(risky, plain).sorted(), tagRepo.userTagIds("u1").sorted())
        assertEquals(setOf(risky), tagRepo.riskAssignments("u1").map { it.tagId }.toSet(), "只有 HIGH/CRITICAL 进风险联动")

        assertTrue(tagRepo.detachTag("u1", plain))
        assertFalse(tagRepo.detachTag("u1", plain), "重复摘标返回 false")
        assertEquals(listOf(risky), tagRepo.userTagIds("u1"))
    }

    @Test
    fun `assign tags returns null for a missing user without leaving rows`() = runBlocking {
        val tag = insertTag("ghost", "LOW")
        assertNull(tagRepo.assignTags("no-such-user", listOf(tag), "MANUAL", "admin"))
        assertEquals(0L, transaction(database) { UserTagAssignments.selectAll().count() })
    }

    @Test
    fun `listUsersByTag filters by name or email query and paginates`() = runBlocking {
        val tag = insertTag("target", "LOW")
        tagRepo.assignTags("u1", listOf(tag), "MANUAL", "admin")
        tagRepo.assignTags("u2", listOf(tag), "MANUAL", "admin")
        tagRepo.assignTags("u3", listOf(tag), "MANUAL", "admin")

        assertEquals(3, tagRepo.listUsersByTag(tag, null, 10, 0).size)
        assertEquals(1, tagRepo.listUsersByTag(tag, "name-u2", 10, 0).map { it.userId }.size)
        assertEquals(listOf("u3"), tagRepo.listUsersByTag(tag, "u3@example.test", 10, 0).map { it.userId })
        assertEquals(emptyList(), tagRepo.listUsersByTag(tag, "no-match", 10, 0))
        assertEquals(2, tagRepo.listUsersByTag(tag, null, 2, 0).size, "limit 生效")
        assertEquals(1, tagRepo.listUsersByTag(tag, null, 2, 2).size, "offset 生效")
    }

    // ---------------- 风控事件 ----------------

    @Test
    fun `risk events round trip through record list ack and reference`() = runBlocking {
        val first = moderationRepo.recordAiDecision("u1", "post", "BLOCK", "matched text", needsReview = true)
        val second = moderationRepo.recordAiDecision("u1", " comment ", "FLAG", null, needsReview = true)

        val pending = moderationRepo.getRiskEvents(limit = 10, needsReview = true)
        assertEquals(2, pending.size)
        assertEquals(setOf(first, second), pending.map { it.id }.toSet())
        assertEquals("POST", pending.first { it.id == first }.source, "source 归一化为大写并 trim")

        assertTrue(moderationRepo.acknowledgeRiskEvent(first))
        assertFalse(moderationRepo.acknowledgeRiskEvent("missing"), "不存在的 id 返回 false")
        assertEquals(1, moderationRepo.getRiskEvents(limit = 10, needsReview = true).size)
        assertEquals(2, moderationRepo.getRiskEvents(limit = 10, needsReview = null).size)

        assertEquals(2, moderationRepo.attachReference(listOf(first, second), "ref-1"))
        assertEquals(0, moderationRepo.attachReference(emptyList(), "ref-1"))
        assertEquals(0, moderationRepo.attachReference(listOf(first), "  "))
        assertEquals(
            setOf("ref-1"),
            transaction(database) {
                RiskEvents.selectAll().where { RiskEvents.referenceId eq "ref-1" }.map { it[RiskEvents.referenceId] }.toSet()
            },
        )
    }

    @Test
    fun `risk events list clamps the limit`() = runBlocking {
        repeat(3) { index ->
            moderationRepo.recordAiDecision("u1", "post", "FLAG", "m$index", needsReview = true)
        }
        assertEquals(1, moderationRepo.getRiskEvents(limit = -5).size, "limit 下限钳到 1")
    }

    // ------------------------------------------------------------------

    private fun insertTag(name: String, riskLevel: String): String {
        val id = "tag-$name"
        transaction(database) {
            UserTags.insert {
                it[UserTags.id] = id
                it[UserTags.name] = name
                it[UserTags.riskLevel] = riskLevel
                it[UserTags.isSystem] = false
                it[UserTags.createdAt] = 1_000L
                it[UserTags.updatedAt] = 1_000L
            }
        }
        return id
    }

    private fun insertAnnouncement(
        audience: String,
        targetTagId: String? = null,
        status: String = "ACTIVE",
        startsAt: Long = 1_000L,
        expiresAt: Long = 9_999_999_999L,
    ): String {
        val id = "ann-${UUID.randomUUID()}"
        transaction(database) {
            SystemAnnouncements.insert {
                it[SystemAnnouncements.id] = id
                it[SystemAnnouncements.title] = "t"
                it[SystemAnnouncements.content] = "c"
                it[SystemAnnouncements.level] = "INFO"
                it[SystemAnnouncements.targetAudience] = audience
                it[SystemAnnouncements.targetTagId] = targetTagId
                it[SystemAnnouncements.startsAt] = startsAt
                it[SystemAnnouncements.expiresAt] = expiresAt
                it[SystemAnnouncements.status] = status
                it[SystemAnnouncements.createdAt] = 1_000L
                it[SystemAnnouncements.updatedAt] = 1_000L
            }
        }
        return id
    }

}
