package com.maodouchat.server.db

import org.jetbrains.exposed.sql.Table

/**
 * B02 账号注销清理作业：与账号注销 DB 事务同提交落库。
 *
 * 提交后的磁盘/会话/广播清理由 [com.maodouchat.server.service.AccountDeletionOrchestrator]
 * 分步执行：失败按退避写回 next_attempt_at 由维护循环重试；进程崩溃留下的 running 行
 * 在 [com.maodouchat.server.service.AccountDeletionOrchestrator.RUNNING_LEASE_MS] 过期后可被重新认领。
 */
object AccountDeletionJobs : Table("account_deletion_jobs") {
    val userId = varchar("user_id", 50)
    val deletedAt = long("deleted_at")
    val payload = text("payload")
    val status = varchar("status", 20).default("pending")
    val attempts = integer("attempts").default(0)
    val lastError = text("last_error").nullable()
    val nextAttemptAt = long("next_attempt_at")
    val createdAt = long("created_at")
    val updatedAt = long("updated_at")

    override val primaryKey = PrimaryKey(userId)

    init {
        index("idx_account_deletion_jobs_due", false, status, nextAttemptAt)
    }
}
