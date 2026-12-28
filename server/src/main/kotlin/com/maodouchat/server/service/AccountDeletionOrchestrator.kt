package com.maodouchat.server.service

import com.maodouchat.server.db.AccountDeletionJobs
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.repository.EncryptedAttachmentRepository
import com.maodouchat.server.repository.GroupMediaReferenceRepository
import com.maodouchat.server.repository.PostRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.less
import org.jetbrains.exposed.sql.SqlExpressionBuilder.lessEq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.or
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import org.slf4j.LoggerFactory

/**
 * B02 账号注销可重试编排器。
 *
 * 账号注销的 DB 事务经 [recordAccountDeletionCleanupInTx] 与清理作业同事务落库；
 * 提交后的磁盘/会话/广播清理按步骤幂等执行：单步失败不跳过后续步骤，失败写回
 * attempts / last_error / next_attempt_at 并按指数退避重试；进程崩溃留下的 running
 * 行超过 [RUNNING_LEASE_MS] 后可被重新认领。
 */
class AccountDeletionOrchestrator(
    private val sessionService: SessionService,
    private val encryptedAttachmentRepo: EncryptedAttachmentRepository,
    private val postRepo: PostRepository,
    private val groupMediaReferenceRepo: GroupMediaReferenceRepository,
    private val disconnectSessions: suspend (userId: String, reason: String) -> Unit,
    private val broadcastGroupRevision: suspend (userId: String, chatId: String, recipientIds: List<String>) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    private val backoffMs: (Int) -> Long = { attempt ->
        minOf(MAX_BACKOFF_MS, BASE_BACKOFF_MS * (1L shl (attempt - 1).coerceIn(0, 6)))
    },
) {
    private val log = LoggerFactory.getLogger(AccountDeletionOrchestrator::class.java)

    /** 执行一个用户的注销清理作业；步骤幂等，可被重试或并发认领保护。 */
    suspend fun run(userId: String): AccountDeletionCleanupOutcome {
        val now = clock()
        val job = serverTransaction {
            AccountDeletionJobs.selectAll().where { AccountDeletionJobs.userId eq userId }.firstOrNull()
        } ?: return AccountDeletionCleanupNotFound
        if (job[AccountDeletionJobs.status] == STATUS_DONE) return AccountDeletionCleanupAlreadyDone

        val claimed = serverTransaction {
            AccountDeletionJobs.update({
                (AccountDeletionJobs.userId eq userId) and (
                    (
                        (AccountDeletionJobs.status eq STATUS_PENDING) and
                            (AccountDeletionJobs.nextAttemptAt lessEq now)
                        ) or
                        (
                            (AccountDeletionJobs.status eq STATUS_RUNNING) and
                                (AccountDeletionJobs.updatedAt less now - RUNNING_LEASE_MS)
                            )
                    )
            }) {
                it[status] = STATUS_RUNNING
                it[updatedAt] = now
            } > 0
        }
        if (!claimed) return AccountDeletionCleanupAlreadyRunning

        val payload = try {
            orchestratorJson.decodeFromString<AccountDeletionCleanupPayload>(job[AccountDeletionJobs.payload])
        } catch (error: Exception) {
            return scheduleRetry(
                userId = userId,
                attempts = job[AccountDeletionJobs.attempts] + 1,
                error = "payload: ${error.javaClass.simpleName}: ${error.message}",
            )
        }

        val failures = mutableListOf<String>()
        suspend fun step(name: String, block: suspend () -> Unit) {
            try {
                block()
            } catch (error: CancellationException) {
                // 取消时释放认领，下一轮可立即重跑（所有步骤幂等）。
                withContext(NonCancellable) {
                    serverTransaction {
                        AccountDeletionJobs.update({ AccountDeletionJobs.userId eq userId }) {
                            it[status] = STATUS_PENDING
                            it[updatedAt] = clock()
                        }
                    }
                }
                throw error
            } catch (error: Exception) {
                log.warn("Account deletion cleanup step {} failed for user {}", name, userId, error)
                failures += "$name: ${error.javaClass.simpleName}: ${error.message}"
            }
        }

        step("revokeSessions") { sessionService.revokeAllUserSessions(userId) }
        step("disconnectSessions") { disconnectSessions(userId, "账号已注销") }
        step("orphanedAttachments") {
            withContext(Dispatchers.IO) {
                payload.orphanedAttachmentIds.forEach(BlobStore::delete)
            }
        }
        step("uploaderAttachments") {
            val deletedIds = encryptedAttachmentRepo.deleteForUploader(userId)
            withContext(Dispatchers.IO) {
                deletedIds.forEach(BlobStore::delete)
            }
        }
        step("posts") { postRepo.deleteAllPostsForAuthor(userId) }
        step("postImages") {
            withContext(Dispatchers.IO) {
                FileStorageService.deletePostImagesForUser(userId)
            }
        }
        step("storyImages") {
            withContext(Dispatchers.IO) {
                FileStorageService.deleteStoryImagesForUser(userId)
                FileStorageService.deleteStoryVoicesForUser(userId)
                FileStorageService.deleteStoryVideosForUser(userId)
            }
        }
        step("groupAvatars") {
            val unreferenced = payload.groupAvatarCandidates
                .filterNot { url -> groupMediaReferenceRepo.isAvatarUrlReferenced(url) }
            withContext(Dispatchers.IO) {
                unreferenced.forEach { url -> FileStorageService.deleteGroupAvatarUrl(url) }
            }
        }
        step("avatar") {
            withContext(Dispatchers.IO) {
                FileStorageService.deleteAvatarUrl(payload.avatarUrl, userId)
            }
        }
        step("groupBroadcasts") {
            payload.groupSnapshots.forEach { snapshot ->
                val remaining = snapshot.recipientIds.filter { it != userId }
                if (remaining.isNotEmpty()) broadcastGroupRevision(userId, snapshot.chatId, remaining)
            }
        }

        if (failures.isEmpty()) {
            val finishedAt = clock()
            serverTransaction {
                AccountDeletionJobs.update({ AccountDeletionJobs.userId eq userId }) {
                    it[status] = STATUS_DONE
                    it[lastError] = null
                    it[updatedAt] = finishedAt
                }
            }
            return AccountDeletionCleanupCompleted
        }
        return scheduleRetry(
            userId = userId,
            attempts = job[AccountDeletionJobs.attempts] + 1,
            error = failures.joinToString("; "),
        )
    }

    /** 维护循环入口：认领并执行到期的 pending 作业与租约过期的 running 作业。 */
    suspend fun runDue(limit: Int = DEFAULT_SWEEP_LIMIT): Int {
        val now = clock()
        val due = serverTransaction {
            AccountDeletionJobs.selectAll().where {
                (
                    (AccountDeletionJobs.status eq STATUS_PENDING) and
                        (AccountDeletionJobs.nextAttemptAt lessEq now)
                    ) or
                    (
                        (AccountDeletionJobs.status eq STATUS_RUNNING) and
                            (AccountDeletionJobs.updatedAt less now - RUNNING_LEASE_MS)
                        )
            }.orderBy(AccountDeletionJobs.nextAttemptAt to SortOrder.ASC)
                .limit(limit)
                .map { it[AccountDeletionJobs.userId] }
        }
        due.forEach { userId ->
            try {
                run(userId)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                log.warn("Account deletion cleanup sweep failed for user {}", userId, error)
            }
        }
        return due.size
    }

    private suspend fun scheduleRetry(userId: String, attempts: Int, error: String): AccountDeletionCleanupRetryScheduled {
        val now = clock()
        val retryAt = now + backoffMs(attempts)
        val summary = error.take(MAX_ERROR_LENGTH)
        serverTransaction {
            AccountDeletionJobs.update({ AccountDeletionJobs.userId eq userId }) {
                it[AccountDeletionJobs.status] = STATUS_PENDING
                it[AccountDeletionJobs.attempts] = attempts
                it[AccountDeletionJobs.lastError] = summary
                it[AccountDeletionJobs.nextAttemptAt] = retryAt
                it[AccountDeletionJobs.updatedAt] = now
            }
        }
        return AccountDeletionCleanupRetryScheduled(attempts, summary, retryAt)
    }

    companion object {
        const val STATUS_PENDING = "pending"
        const val STATUS_RUNNING = "running"
        const val STATUS_DONE = "done"

        /** running 行超过该时长视为执行者崩溃，可被维护循环重新认领。 */
        const val RUNNING_LEASE_MS = 5L * 60L * 1_000L
        const val BASE_BACKOFF_MS = 30L * 1_000L
        const val MAX_BACKOFF_MS = 60L * 60L * 1_000L
        const val MAX_ERROR_LENGTH = 1_000
        const val DEFAULT_SWEEP_LIMIT = 20
    }
}

private val orchestratorJson = Json { ignoreUnknownKeys = true }

/**
 * 在账号注销 DB 事务内调用：清理作业与注销事实同提交（事务回滚则作业一起回滚）。
 */
fun recordAccountDeletionCleanupInTx(
    userId: String,
    deletedAt: Long,
    orphanedAttachmentIds: List<String>,
    avatarUrl: String?,
    groupAvatarCandidates: List<String>,
    groupSnapshots: List<Pair<String, List<String>>>,
    now: Long = System.currentTimeMillis(),
) {
    val payload = AccountDeletionCleanupPayload(
        orphanedAttachmentIds = orphanedAttachmentIds,
        avatarUrl = avatarUrl,
        groupAvatarCandidates = groupAvatarCandidates,
        groupSnapshots = groupSnapshots.map { (chatId, recipientIds) ->
            AccountDeletionGroupSnapshot(chatId = chatId, recipientIds = recipientIds)
        },
    )
    AccountDeletionJobs.insert {
        it[AccountDeletionJobs.userId] = userId
        it[AccountDeletionJobs.deletedAt] = deletedAt
        it[AccountDeletionJobs.payload] = orchestratorJson.encodeToString(payload)
        it[status] = AccountDeletionOrchestrator.STATUS_PENDING
        it[attempts] = 0
        it[nextAttemptAt] = now
        it[createdAt] = now
        it[updatedAt] = now
    }
}
