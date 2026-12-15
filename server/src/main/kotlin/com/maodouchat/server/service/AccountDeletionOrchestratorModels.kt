package com.maodouchat.server.service

import kotlinx.serialization.Serializable

/** 注销清理载荷：随账号注销 DB 事务一起落库，供失败/崩溃后重试。 */
@Serializable
data class AccountDeletionCleanupPayload(
    val orphanedAttachmentIds: List<String> = emptyList(),
    val avatarUrl: String? = null,
    val groupAvatarCandidates: List<String> = emptyList(),
    val groupSnapshots: List<AccountDeletionGroupSnapshot> = emptyList(),
)

@Serializable
data class AccountDeletionGroupSnapshot(
    val chatId: String,
    val recipientIds: List<String>,
)

/** 注销清理编排一次执行的结果。 */
sealed interface AccountDeletionCleanupOutcome

/** 本次执行全部清理步骤成功，作业标记 done。 */
data object AccountDeletionCleanupCompleted : AccountDeletionCleanupOutcome

/** 作业已是 done，重复执行 no-op。 */
data object AccountDeletionCleanupAlreadyDone : AccountDeletionCleanupOutcome

/** 作业不存在（例如老版本已注销账号没有作业行）。 */
data object AccountDeletionCleanupNotFound : AccountDeletionCleanupOutcome

/** 作业正在被其他执行者认领（未到 next_attempt_at 或 running 租约未过期）。 */
data object AccountDeletionCleanupAlreadyRunning : AccountDeletionCleanupOutcome

/** 至少一个步骤失败：已写回 attempts/last_error/next_attempt_at，等待重试。 */
data class AccountDeletionCleanupRetryScheduled(
    val attempts: Int,
    val error: String,
    val nextAttemptAt: Long,
) : AccountDeletionCleanupOutcome
