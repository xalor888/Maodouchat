package com.maodouchat.server.db

import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.transactions.TransactionManager
import java.util.concurrent.locks.ReentrantLock

/** 当前连接的数据库是否为 H2（测试常用）。H2 2.x 不支持 Exposed 单键 upsert 生成的 MERGE ... USING (VALUES)。 */
internal fun isH2Db(): Boolean =
    TransactionManager.current().db.vendor.contains("h2", ignoreCase = true)


/**
 * Test/dev fixture: create missing tables/columns without recording migration versions.
 *
 * Production startup must call [com.maodouchat.server.db.migration.runDatabaseMigrations]
 * only — baseline expand lives in migration v1 (`applyBaselineSchemaMigration`).
 */
fun initDatabase() {
    org.jetbrains.exposed.sql.transactions.transaction {
        createSchemaTables()
    }
}

/**
 * `SchemaUtils.createMissingTablesAndColumns` 是「先查存在、再建」的非原子序列：两个并发调用
 * 会同时判定某索引缺失、然后同时 `CREATE INDEX`，后者直接抛
 * `JdbcSQLSyntaxErrorException: Index "…" already exists`（实测 8 并发 7 次失败）。
 * 测试夹具（`initDatabase`）与 migration v1（`applyBaselineSchemaMigration`）可能在不同线程
 * 同时触发建表，CI 因此偶发红在 `initDatabase()`。这里用 JVM 级锁把整段 DDL 串行化；
 * 生产启动只跑一次迁移，锁是零成本的。
 */
private val schemaInitLock = ReentrantLock()

/**
 * Expand-phase schema materialization shared by migration v1 and test fixtures.
 * Versioned data changes belong in [com.maodouchat.server.db.migration.runDatabaseMigrations].
 */
internal fun createSchemaTables() {
    schemaInitLock.lock()
    try {
        createSchemaTablesUnlocked()
    } finally {
        schemaInitLock.unlock()
    }
}

private fun createSchemaTablesUnlocked() {
    SchemaUtils.createMissingTablesAndColumns(
            Users, Chats, ChatParticipants, ChatUserSettings, GroupAuditLogs,
            EncryptedAttachments, SignalKeys, SignalDevices, SignalingMessages, SignalingWatermarks,
            Posts, PostImageClaims, PostLikes, PostComments, CommentLikes,
            BlockedUsers, UserLocations, AuthSessions, RefreshTokens, RevokedAccessTokens, StarMessages, PinnedMessages,
            NotificationPreferences,
            PushTokens, GroupPolls, GroupPollVotes, BotApps, BotCommandLogs, BotUpdateInbox, BotWebhookOutbox, Reports, ModerationAuditLog, AiAuditLogs, ModerationRules,
            RiskEvents, DirectChatPairs, SecretChatPairs, FriendRequests, Friendships, ChatFolders, ClientPrefs, SystemSettings,
            // 9.3xx：群邀请同意流程（成员入群前须本人接受）
            GroupInvitations,
            // 群玩法 B3：群签到 / 群接龙 / 群 PK（表定义见 PollTables.kt）
            GroupCheckins, GroupChains, GroupChainEntries, GroupPkRounds, GroupPkVotes,
            // B6 运维增强：用户标签先于公告建表（公告 target_tag_id 外键引用 user_tags.id）
            UserTags, UserTagAssignments, SystemAnnouncements, AnnouncementAcks, AuditExportRecords,
            RateLimitStatsSnapshots, DeviceEventSequences, DeviceEventConsistencyLog,
            // V2 messaging owns durable per-device delivery. WebSocket is notification only.
            MessagingV2Messages, MessagingV2Envelopes, ServiceMessages, ServiceMessageReactions,
            // B01 后台周期任务租约（双实例下同一任务同时只跑一份）。
            JobLeases,
    )
}

/**
 * Executes a lightweight validation query (`SELECT 1`) to check whether the database is responsive.
 */
fun isDatabaseReady(): Boolean {
    return try {
        org.jetbrains.exposed.sql.transactions.transaction {
            exec("SELECT 1") { rs -> rs.next() } ?: false
        }
    } catch (_: Throwable) {
        false
    }
}

