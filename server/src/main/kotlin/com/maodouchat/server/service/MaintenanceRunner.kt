package com.maodouchat.server.service

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.repository.expireStalePending
import com.maodouchat.server.repository.purgeAdminOperationalData
import com.maodouchat.server.repository.purgeResolvedOlderThan
import com.maodouchat.server.repository.AiRepository
import com.maodouchat.server.repository.AuthTokenRepository
import com.maodouchat.server.repository.deleteExpired
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.FriendRepository
import com.maodouchat.server.repository.GroupAuditRepository
import com.maodouchat.server.repository.GroupCheckinRepository
import com.maodouchat.server.repository.OidcAuthRepository
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.ReportWorkflow
import com.maodouchat.server.repository.SignalKeyRepository
import com.maodouchat.server.repository.StoryRepository
import com.maodouchat.server.repository.UserSyncRepository
import com.maodouchat.server.repository.purgeConsumedPreKeys
import com.maodouchat.server.repository.purgeOldAuditLogs
import com.maodouchat.server.messaging.retention.MailboxRetentionService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory

/**
 * 后台周期维护运行时（循环本体彻底出 `Routing.kt`）。
 *
 * 两个循环：6h 清理组（13 个幂等清理任务）+ 15min 会话过期组。
 * 每个任务按名抢 `JobLease`（双实例互斥），执行经 `runTracked`
 * 接入 `BackgroundTaskHealth`（readiness 可见）。
 */
class MaintenanceRunner(
    private val orphanGcJob: OrphanGcJob,
    private val aiRepo: AiRepository,
    private val friendRepo: FriendRepository,
    private val groupAuditRepo: GroupAuditRepository,
    private val signalKeyRepo: SignalKeyRepository,
    private val postRepo: PostRepository,
    private val reportRepo: ReportWorkflow,
    private val authTokenRepo: AuthTokenRepository,
    private val mailboxRetention: MailboxRetentionService = MailboxRetentionService(),
    private val jobLease: JobLease = JobLease(),
    private val accountDeletionOrchestrator: AccountDeletionOrchestrator? = null,
    private val oidcAuthRepo: OidcAuthRepository = OidcAuthRepository(),
    private val userSyncRepo: UserSyncRepository = UserSyncRepository(),
    private val storyRepo: StoryRepository = StoryRepository(),
) {
    private val log = LoggerFactory.getLogger(MaintenanceRunner::class.java)

    fun start(scope: CoroutineScope): List<Job> {
        if (!isEnabled()) {
            log.info("Maintenance runner disabled ({}={})", ENABLED_PROPERTY, "false")
            return emptyList()
        }
        val jobs = mutableListOf(
            scope.launch {
                while (isActive) {
                    // 周期任务经 BackgroundTaskHealth 追踪成功/连续失败，供 readiness 覆盖。
                    runLeased("orphanGc", SIX_HOURS_PLUS, "Orphan blob/media GC failed") { orphanGcJob.run() }
                    runLeased("aiAuditPurge", SIX_HOURS_PLUS, "AI audit log purge failed") { aiRepo.purgeOldAuditLogs() }
                    runLeased("adminOpsPurge", SIX_HOURS_PLUS, "Admin operational data purge failed") { purgeAdminOperationalData() }
                    runLeased("friendExpiry", SIX_HOURS_PLUS, "Stale friend request expiry failed") { friendRepo.expireStalePending() }
                    runLeased("groupPlayPurge", SIX_HOURS_PLUS, "Group play data purge failed") { GroupCheckinRepository.purgeOldData() }
                    runLeased("groupAuditPurge", SIX_HOURS_PLUS, "Group audit log purge failed") { groupAuditRepo.purgeOlderThan() }
                    runLeased("botCommandLogPurge", SIX_HOURS_PLUS, "Bot command log purge failed") { BotRepository.purgeOldCommandLogs() }
                    runLeased("botInboxPurge", SIX_HOURS_PLUS, "Bot inbox purge failed") { BotRepository.purgeOldInbox() }
                    runLeased("botWebhookOutboxPurge", SIX_HOURS_PLUS, "Bot webhook outbox purge failed") { BotRepository.purgeOldWebhookOutbox() }
                    runLeased("prekeyPurge", SIX_HOURS_PLUS, "Consumed prekey purge failed") { signalKeyRepo.purgeConsumedPreKeys() }
                    // 清理已删除评论的残留点赞
                    runLeased("orphanCommentLikePurge", SIX_HOURS_PLUS, "Orphaned comment like purge failed") { postRepo.purgeOrphanedCommentLikes() }
                    runLeased("reportPurge", SIX_HOURS_PLUS, "Resolved report purge failed") { reportRepo.purgeResolvedOlderThan() }
                    runLeased("userEventsPurge", SIX_HOURS_PLUS, "User sync event purge failed") {
                        val cutoffMs = System.currentTimeMillis() - ServerConfig.userEventRetentionDays * MILLIS_PER_DAY
                        userSyncRepo.purgeEventsOlderThan(cutoffMs)
                    }
                    delay(SIX_HOURS_MS)
                }
            },
            scope.launch {
                while (isActive) {
                    runLeased("mailboxRetention", MAILBOX_RETENTION_LEASE_MS, "Mailbox retention purge failed") {
                        var more = true
                        var batches = 0
                        while (more && batches < MAILBOX_RETENTION_MAX_BATCHES) {
                            more = mailboxRetention.purgeBatch().hasMore
                            batches++
                        }
                    }
                    delay(MAILBOX_RETENTION_INTERVAL_MS)
                }
            },
            scope.launch {
                while (isActive) {
                    runLeased("authSessionExpiry", 30L * 60L * 1_000L, "Expired authentication session cleanup failed") {
                        authTokenRepo.deleteExpired()
                        val now = System.currentTimeMillis()
                        oidcAuthRepo.deleteExpiredLoginStates(now)
                        oidcAuthRepo.deleteExpiredExchangeCodes(now)
                        storyRepo.purgeExpiredStories(now)
                    }
                    delay(15L * 60L * 1_000L)
                }
            },
        )
        if (accountDeletionOrchestrator != null) {
            val orchestrator = accountDeletionOrchestrator
            jobs += scope.launch {
                while (isActive) {
                    runLeased(
                        "accountDeletionCleanup",
                        5L * 60L * 1_000L,
                        "Account deletion cleanup retry failed",
                    ) { orchestrator.runDue() }
                    delay(60L * 1_000L)
                }
            }
        }
        return jobs
    }

    /**
     * 停止并等待循环真正收敛。
     *
     * `cancel()` 只是请求取消，返回不代表协程已退出：[start] 的两个循环在 `delay()` 之前
     * 没有任何挂起点，因此取消后它仍会跑完当前这一轮清理。若此时另一个测试方法已经
     * `Database.connect` 了新库（Exposed 的 `transaction {}` 取进程级「最近一次 connect 的库」），
     * 遗留 SQL 就会打到别人的库上，报 `Table ... not found`，即 CI 里那条随机红。
     */
    suspend fun stop(jobs: List<Job>) {
        jobs.forEach { it.cancel() }
        jobs.forEach { it.join() }
    }

    // 双实例下同一任务同时只跑一份。抢不到租约直接跳过本轮
    //（幂等清理任务漏一轮无害）；跑完即释放，崩溃残留由 TTL 回退。
    // TTL 略大于循环间隔：崩溃最多跳过约一轮。
    private suspend fun runLeased(name: String, ttlMs: Long, logMessage: String, block: suspend () -> Unit) {
        if (!jobLease.tryAcquire(name, ttlMs)) {
            log.debug("Skipping {}: lease held by another instance", name)
            return
        }
        try {
            runTracked(name, logMessage, block)
        } finally {
            jobLease.release(name)
        }
    }

    companion object {
        private const val SIX_HOURS_MS = 6L * 60L * 60L * 1_000L
        private const val MILLIS_PER_DAY = 86_400_000L
        private const val MAILBOX_RETENTION_INTERVAL_MS = 60L * 60L * 1_000L
        private const val MAILBOX_RETENTION_LEASE_MS = 2L * 60L * 60L * 1_000L
        private const val MAILBOX_RETENTION_MAX_BATCHES = 20
        private const val SIX_HOURS_PLUS = 7L * 60L * 60L * 1_000L

        /**
         * 后台维护总开关，默认开启（生产行为不变）。
         *
         * 为什么需要：同一 JVM 内多个测试方法共用 Exposed 的进程级默认库，而维护循环
         * 启动即跑、`ApplicationStopped` 的取消在旧实现里是异步的，会跨方法串台。
         * 测试不需要后台维护，`server/build.gradle.kts` 的 Test 任务统一置 false，
         * 从根上不再启动循环（同时保留 [stop] 的同步收敛，生产关停语义也一致）。
         */
        const val ENABLED_PROPERTY = "MAINTENANCE_RUNNER_ENABLED"

        fun isEnabled(
            readEnv: (String) -> String? = System::getenv,
            readProperty: (String) -> String? = System::getProperty,
        ): Boolean {
            val raw = readEnv(ENABLED_PROPERTY)?.takeIf { it.isNotBlank() }
                ?: readProperty(ENABLED_PROPERTY)?.takeIf { it.isNotBlank() }
                ?: return true
            return raw.trim().toBooleanStrictOrNull() ?: true
        }
    }
}
