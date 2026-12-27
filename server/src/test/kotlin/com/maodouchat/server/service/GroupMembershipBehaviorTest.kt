package com.maodouchat.server.service

import com.maodouchat.server.db.BlockedUsers
import com.maodouchat.server.db.BotApps
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.GroupAuditLogs
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.repository.AddOwnedBotResult
import com.maodouchat.server.repository.BotCreateResult
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.ConversationCreationRepository
import com.maodouchat.server.repository.GroupAuditRepository
import com.maodouchat.server.repository.GroupMemberMutationResult
import com.maodouchat.server.repository.GroupMembershipRepository
import com.maodouchat.server.repository.GroupModerationRepository
import com.maodouchat.server.repository.TransferOwnershipResult
import com.maodouchat.server.repository.create
import com.maodouchat.server.repository.memberRevision
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import org.junit.jupiter.api.AfterEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/**
 * 群成员 / 群禁言 / 群审计服务行为安全网：验证收敛到 `suspend` + `serverTransaction` +
 * 单事务 `*InTx` 助手后，受众快照、revision、权限校验、Bot 归属与启用检查、审计裁剪语义保持不变。
 */
class GroupMembershipBehaviorTest {
    private var database: Database? = null

    private fun setupDb() {
        val dbUrl =
            "jdbc:h2:mem:group-membership-behavior-${COUNTER.incrementAndGet()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        database = Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
        transaction {
            listOf("owner", "admin", "member", "outsider", "blocked").forEach { uid ->
                Users.insert {
                    it[id] = uid
                    it[name] = uid
                    it[email] = "$uid@test.local"
                    it[passwordHash] = "x"
                }
            }
            BlockedUsers.insert {
                it[blockerId] = "owner"
                it[blockedId] = "blocked"
            }
        }
    }

    @AfterEach
    fun tearDownDb() {
        database?.let(TransactionManager::closeAndUnregister)
        database = null
    }

    @Test
    fun `membership service preserves atomic snapshot revision and guard semantics`() = runBlocking {
        setupDb()
        val repo = GroupMembershipRepository()
        val service = GroupMembershipService(repo)
        val group = ConversationCreationRepository().create(
            participantIds = listOf("owner", "admin", "member"),
            isGroup = true,
            groupName = "Atomic Group",
            creatorId = "owner",
        )
        assertEquals(1L, repo.memberRevision(group.id))
        assertNull(repo.memberRevision("missing-chat"))

        val promoted = service.updateRole(group.id, "owner", "admin", "ADMIN")
        assertEquals(GroupMemberMutationResult.UPDATED, promoted.result)
        assertEquals(setOf("owner", "admin", "member"), promoted.recipientsBefore.toSet())
        assertEquals(2L, promoted.memberRevisionAfter)

        val blockedAdd = service.addMembers(group.id, "owner", listOf("blocked"), maxMembers = 10)
        assertEquals(GroupMemberMutationResult.BLOCKED, blockedAdd.result.result)
        assertEquals("blocked", blockedAdd.result.blockedUserId)
        assertEquals(2L, blockedAdd.memberRevisionAfter)

        val added = service.addMembers(group.id, "admin", listOf("outsider", "outsider", "member"), maxMembers = 10)
        assertEquals(GroupMemberMutationResult.UPDATED, added.result.result)
        assertEquals(listOf("outsider"), added.result.addedUserIds)
        assertEquals(setOf("owner", "admin", "member"), added.recipientsBefore.toSet())
        assertEquals(3L, added.memberRevisionAfter)

        val selfRemove = service.removeMember(group.id, "admin", "admin")
        assertEquals(GroupMemberMutationResult.SELF_NOT_ALLOWED, selfRemove.result)
        assertEquals(3L, selfRemove.memberRevisionAfter)

        val ownerRemove = service.removeMember(group.id, "admin", "owner")
        assertEquals(GroupMemberMutationResult.OWNER_PROTECTED, ownerRemove.result)
        assertEquals(3L, ownerRemove.memberRevisionAfter)

        val transferSelf = service.transferOwnership(group.id, "owner", "owner")
        assertEquals(TransferOwnershipResult.SAME_USER, transferSelf.result)
        assertEquals(3L, transferSelf.memberRevisionAfter)

        val removed = service.removeMember(group.id, "admin", "outsider")
        assertEquals(GroupMemberMutationResult.UPDATED, removed.result)
        assertEquals(setOf("owner", "admin", "member", "outsider"), removed.recipientsBefore.toSet())
        assertEquals(4L, removed.memberRevisionAfter)
        assertEquals(4L, repo.memberRevision(group.id))
    }

    @Test
    fun `addOwnedBot enforces ownership enabled state and records admin membership atomically`() = runBlocking {
        setupDb()
        val repo = GroupMembershipRepository()
        val service = GroupMembershipService(repo)
        val group = ConversationCreationRepository().create(
            participantIds = listOf("owner", "member"),
            isGroup = true,
            groupName = "Bot Group",
            creatorId = "owner",
        )
        val ownerBot = BotRepository.create("owner", "Owner Bot", "owner_bot_r11", "desc")
        val foreignBot = BotRepository.create("member", "Foreign Bot", "foreign_bot_r11", "desc")
        assertIs<BotCreateResult.Success>(ownerBot)
        assertIs<BotCreateResult.Success>(foreignBot)

        val notOwned = service.addOwnedBot(group.id, "owner", foreignBot.bot.id, maxMembers = 10)
        assertEquals(AddOwnedBotResult.BOT_NOT_OWNED, notOwned.result)
        assertEquals(1L, notOwned.memberRevisionAfter)

        val added = service.addOwnedBot(group.id, "owner", ownerBot.bot.id, maxMembers = 10)
        assertEquals(AddOwnedBotResult.ADDED, added.result)
        assertEquals(setOf("owner", "member"), added.recipientsBefore.toSet())
        assertEquals(2L, added.memberRevisionAfter)
        transaction {
            val role = ChatParticipants.selectAll()
                .where { ChatParticipants.chatId eq group.id }
                .associate { it[ChatParticipants.userId] to it[ChatParticipants.role] }
                .getValue(ownerBot.bot.id)
            assertEquals("ADMIN", role)
        }

        val duplicate = service.addOwnedBot(group.id, "owner", ownerBot.bot.id, maxMembers = 10)
        assertEquals(AddOwnedBotResult.ALREADY_MEMBER, duplicate.result)
        assertEquals(2L, duplicate.memberRevisionAfter)

        val transferToBot = service.transferOwnership(group.id, "owner", ownerBot.bot.id)
        assertEquals(TransferOwnershipResult.TARGET_IS_BOT, transferToBot.result)
        assertEquals(2L, transferToBot.memberRevisionAfter)

        val disabledBot = BotRepository.create("owner", "Disabled Bot", "disabled_bot_r11", "desc")
        assertIs<BotCreateResult.Success>(disabledBot)
        transaction {
            BotApps.update({ BotApps.id eq disabledBot.bot.id }) { it[enabled] = false }
        }
        val disabledResult = service.addOwnedBot(group.id, "owner", disabledBot.bot.id, maxMembers = 10)
        assertEquals(AddOwnedBotResult.BOT_DISABLED, disabledResult.result)
        assertEquals(2L, disabledResult.memberRevisionAfter)
    }

    @Test
    fun `moderation mute and audit purge preserve protection and retention semantics`() = runBlocking {
        setupDb()
        val group = ConversationCreationRepository().create(
            participantIds = listOf("owner", "admin", "member"),
            isGroup = true,
            groupName = "Moderation Group",
            creatorId = "owner",
        )
        val membership = GroupMembershipService(GroupMembershipRepository())
        assertEquals(
            GroupMemberMutationResult.UPDATED,
            membership.updateRole(group.id, "owner", "admin", "ADMIN").result,
        )

        val moderation = GroupModerationRepository()
        assertEquals(
            GroupMemberMutationResult.OWNER_PROTECTED,
            moderation.updateMemberMute(group.id, "admin", "owner", System.currentTimeMillis() + 60_000L),
        )
        assertEquals(
            GroupMemberMutationResult.UPDATED,
            moderation.updateMemberMute(group.id, "admin", "member", System.currentTimeMillis() + 60_000L),
        )
        assertEquals(
            GroupMemberMutationResult.UPDATED,
            moderation.updateMemberMute(group.id, "admin", "member", -5L),
        )
        transaction {
            val mutedUntil = ChatParticipants.selectAll()
                .where { ChatParticipants.chatId eq group.id }
                .associate { it[ChatParticipants.userId] to it[ChatParticipants.mutedUntil] }
                .getValue("member")
            assertEquals(0L, mutedUntil)
        }

        val now = System.currentTimeMillis()
        transaction {
            GroupAuditLogs.insert {
                it[id] = "audit-old"
                it[chatId] = group.id
                it[actorId] = "owner"
                it[action] = "OLD_ACTION"
                it[targetUserId] = "member"
                it[createdAt] = now - 400L * 86_400_000L
            }
            GroupAuditLogs.insert {
                it[id] = "audit-blocked"
                it[chatId] = group.id
                it[actorId] = "blocked"
                it[action] = "BLOCKED_ACTION"
                it[targetUserId] = "member"
                it[createdAt] = now
            }
        }
        val auditRepo = GroupAuditRepository()
        val purged = auditRepo.purgeOlderThan(retentionDays = 365)
        assertEquals(1, purged)

        val visible = auditRepo.list(group.id, limit = 50, offset = 0, viewerId = "owner")
        assertEquals(false, visible.any { it.id == "audit-old" || it.id == "audit-blocked" })
        assertEquals(true, visible.any { it.action == "MEMBER_MUTED" })
        assertEquals(true, visible.any { it.action == "MEMBER_UNMUTED" })
    }

    private companion object {
        val COUNTER = AtomicInteger()
    }
}
