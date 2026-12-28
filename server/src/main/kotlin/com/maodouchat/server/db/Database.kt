package com.maodouchat.server.db

import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.experimental.newSuspendedTransaction
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.exceptions.ExposedSQLException
import kotlinx.coroutines.Dispatchers
import java.util.concurrent.locks.ReentrantLock

/** 当前连接的数据库是否为 H2（测试常用）。H2 2.x 不支持 Exposed 单键 upsert 生成的 MERGE ... USING (VALUES)。 */
internal fun isH2Db(): Boolean =
    TransactionManager.current().db.vendor.contains("h2", ignoreCase = true)

/**
 * 服务端挂起事务的统一入口：显式绑定当前 Database（最近一次 connect 的库）。
 *
 * 为什么不能直接写 `newSuspendedTransaction(Dispatchers.IO) { }`：Exposed 0.46 会把每个
 * 线程的 `TransactionManager` 钉在它第一次开事务时的库上，而 `Dispatchers.IO` 是 JVM 全局
 * 线程池。同一个 JVM 里先后连过两个库（测试里每个 `testApplication` 一个库）时，复用到的
 * IO 线程仍指向旧库，于是刚写入的登录会话/用户读不到，表现为随机的
 * `401 Token 无效或已过期`、空列表之类的断言红，而建表一切正常。
 *
 * 显式传 db 后，事务不再依赖线程状态；生产只连一个库，行为不变。
 */
suspend fun <T> serverTransaction(block: suspend Transaction.() -> T): T =
    newSuspendedTransaction(Dispatchers.IO, db = TransactionManager.defaultDatabase, statement = block)


/**
 * Test/dev fixture: create missing tables/columns without recording migration versions.
 *
 * Production startup must call [com.maodouchat.server.db.migration.runDatabaseMigrations]
 * only — baseline expand lives in migration v1 (`applyBaselineSchemaMigration`).
 */
fun initDatabase() {
    // `createMissingTablesAndColumns` 的建表/建索引不是原子的（先查存在再建，详见 schemaInitLock）。
    // 测试夹具这条路径在 CI 上偶发 `JdbcSQLSyntaxErrorException`、rerun 即过，是瞬时 DDL 竞态。
    // 这里每次重试都开一个全新事务（失败的 DDL 可能已毒化当前事务），最多 3 次；仍失败才抛出，
    // 并把 Exposed 实际执行的 SQL 带上，便于定位。生产启动走 runDatabaseMigrations()，不受影响。
    var last: ExposedSQLException? = null
    repeat(3) {
        try {
            // 显式绑定「最近一次 connect 的库」：Exposed 0.46 会把每个线程的 TransactionManager
            // 钉在它第一次开事务时的库上（newSuspendedTransaction 结束后也不会清）。同一 JVM 内
            // 多测试方法各 connect 新库时，无参事务可能仍落到上一个方法的库，于是新库一张表都没有、
            // 后续业务 SQL 报 "table not found"。建表必须无条件打到默认库。
            transaction(TransactionManager.defaultDatabase) { createSchemaTables() }
            // 建表完成后清掉本线程钉住的旧 manager：否则紧随其后的 createDefaultUsers()/种子
            // 写入会被写到上一个测试方法的库里（数据串台→登录 401 之类的断言红，而不是建表报错）。
            return
        } catch (e: ExposedSQLException) {
            last = e
        }
    }
    throw IllegalStateException(
        "initDatabase 建表在 3 次尝试后仍失败，最后一条 SQL：${last?.causedByQueries()?.lastOrNull()}",
        last,
    )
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
            PushTokens, GroupPolls, GroupPollVotes, BotApps, BotCommandLogs, BotUpdateInbox, BotWebhookOutbox, Reports, ModerationAuditLog, AiAuditLogs, AiUserSettings, ModerationRules,
            RiskEvents, DirectChatPairs, SecretChatPairs, FriendRequests, Friendships, ChatFolders, ClientPrefs, SystemSettings,
            // 群邀请同意流程（成员入群前须本人接受）
            GroupInvitations,
            // 群玩法：群签到 / 群接龙 / 群 PK（表定义见 PollTables.kt）
            GroupCheckins, GroupChains, GroupChainEntries, GroupPkRounds, GroupPkVotes,
            // B6 运维增强：用户标签先于公告建表（公告 target_tag_id 外键引用 user_tags.id）
            UserTags, UserTagAssignments, SystemAnnouncements, AnnouncementAcks, AuditExportRecords,
            // B1 联邦出站投递队列（持久化；进程内实现仅用于测试）
            FederationDeliveryQueue,
            // B1 联邦入站重放票据（跨实例去重；进程内实现仅用于单实例/测试）
            FederationReplayKeys,
            FederationFollowers,
            FederationFollowing,
            RateLimitStatsSnapshots, DeviceEventSequences, DeviceEventConsistencyLog,
            // V2 messaging owns durable per-device delivery. WebSocket is notification only.
            MessagingV2Messages, MessagingV2Envelopes, ServiceMessages, ServiceMessageReactions,
            // B01 后台周期任务租约（双实例下同一任务同时只跑一份）。
            JobLeases,
            // B02 账号注销可重试清理作业。
            AccountDeletionJobs,
            // P1-3 TG 式在线状态例外名单（Always Share With / Never Share With）。
            PresenceExceptions,
            // P1-5 频道消息去重阅读数。
            ChannelMessageViews,
            // OIDC Authorization Code + PKCE 临时状态、外部身份绑定与一次性 exchange code。
            OidcLoginStates, OauthIdentities, OidcExchangeCodes,
            // Phase 4 统一事件流协议：per-device 同步游标与 O(1) 扇出用户事件日志。
            UserSyncPoints, UserEvents,
            // 频道讨论群第一步：频道与讨论群绑定关系；第二步：帖子评论独立存储表。
            ChannelDiscussionLinks, ChannelPostComments,
            ChannelPublisherSettingsTable,
            Stories, StoryViews, StoryReactions, StoryCloseFriends,
            ChatTopics, ChatTopicMessages, ChatTopicReadStates,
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

