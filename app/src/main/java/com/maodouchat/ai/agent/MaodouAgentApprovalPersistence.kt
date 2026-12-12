package com.maodouchat.ai.agent

import android.content.Context
import com.maodouchat.core.model.BallState
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.AgentPendingApprovalEntity
import com.maodouchat.data.local.entity.AgentToolAuditEntity
import com.maodouchat.domain.messaging.AgentToolArgs
import com.maodouchat.domain.messaging.AgentToolCall
import com.maodouchat.domain.messaging.AgentToolHostPolicy
import com.maodouchat.domain.messaging.AgentToolPreview
import com.maodouchat.domain.messaging.PendingAgentApproval
import java.util.UUID

/**
 * 待审批卡落库：只存工具名、参数与 10 分钟有效期，不存正文。
 *
 * 状态机：内存态（引擎发出 NeedsApproval）→ 落库态（同一会话一行）→
 * 进程重建时读回未过期行 → 用户拒绝 / 过期清理并写审计。
 *
 * 凭证约束：本分支引擎的 `approvedCall` 没有一次性凭证，恢复后**不能**直接
 * 重放旧批准（否则等于伪造一次跨进程审批）。因此恢复路径只允许拒绝，并明确
 * 提示用户重发请求；正常路径的批准仍走原 `approvePending`。
 */
internal object MaodouAgentApprovalPersistence {

    const val TTL_MS: Long = 10 * 60 * 1000L

    const val REASON_REJECTED: String = "rejected"
    const val REASON_EXPIRED: String = "expired"

    /** 过期提示只针对最近 24 小时内刚过期、且有 expired 审计的行。 */
    const val NOTICE_WINDOW_MS: Long = 24 * 60 * 60 * 1000L

    internal val defaultDatabaseProvider: (Context) -> AppDatabase = { context ->
        LocalAiRoomAccess.database(context)
    }
    internal var databaseProvider: (Context) -> AppDatabase = defaultDatabaseProvider

    internal val defaultOwnerProvider: (Context) -> String = { context ->
        LocalAiRoomAccess.ownerUserId(context)
    }
    internal var ownerProvider: (Context) -> String = defaultOwnerProvider

    internal var clock: () -> Long = { System.currentTimeMillis() }

    /** 内存态 → 落库态。写失败不影响本轮继续等待审批。 */
    fun persist(
        context: Context,
        pending: PendingAgentApproval,
        sessionId: String? = MaodouAgentService.currentSessionId.value,
    ) {
        val ownerUserId = ownerProvider(context)
        val targetSessionId = sessionId.orEmpty()
        if (ownerUserId.isBlank() || targetSessionId.isBlank()) return
        val now = clock()
        runCatching {
            LocalAiRoomAccess.onDb {
                databaseProvider(context).agentPendingApprovalDao().replaceForSession(
                    AgentPendingApprovalEntity(
                        id = pending.call.id.ifBlank { "approval_${UUID.randomUUID()}" },
                        ownerUserId = ownerUserId,
                        sessionId = targetSessionId,
                        toolName = pending.call.name,
                        argsJson = pending.call.argumentsJson,
                        createdAt = now,
                        expiresAt = now + TTL_MS,
                    )
                )
            }
        }
    }

    /** 进程重建 / 切回会话：读回未过期且属于当前账号的审批。 */
    fun restore(context: Context, sessionId: String): PendingAgentApproval? {
        val ownerUserId = ownerProvider(context)
        if (ownerUserId.isBlank() || sessionId.isBlank()) return null
        val row = runCatching {
            LocalAiRoomAccess.onDb {
                databaseProvider(context).agentPendingApprovalDao()
                    .latestActive(ownerUserId, sessionId, clock())
            }
        }.getOrNull() ?: return null
        return decode(context, row, ownerUserId)
    }

    /** 参数 JSON 损坏的行丢弃（不崩、不恢复），只在日志层面留下计数。 */
    private fun decode(
        context: Context,
        row: AgentPendingApprovalEntity,
        ownerUserId: String,
    ): PendingAgentApproval? {
        runCatching {
            org.json.JSONObject(row.argsJson.ifBlank { "{}" })
        }.getOrNull() ?: run {
            discard(context, ownerUserId, row.id)
            return null
        }
        val call = AgentToolCall(id = row.id, name = row.toolName, argumentsJson = row.argsJson)
        val preview = AgentToolPreview.preview(call.name, AgentToolArgs.parseArgs(call.argumentsJson))
            ?: AgentToolHostPolicy.previewFallback(call.name, call.argumentsJson)
        return PendingAgentApproval(
            call = call,
            preview = preview,
            restoredFromDisk = true,
        )
    }

    /**
     * 拒绝结算：删行并写 rejected 审计；没有可结算行时返回 false。
     *
     * 幂等判据是「该 id 是否已有 rejected 审计」：行被删、审计已写之后，
     * 任何再次交付同一 `toolCall.id` 的路径都返回 false，调用方不得再造回执。
     */
    fun recordRejected(context: Context, pending: PendingAgentApproval): Boolean =
        settle(context, pending.call.id, pending.call.name, REASON_REJECTED)

    /**
     * 清理过期行；其中若有「刚过期」（[NOTICE_WINDOW_MS] 内）的行返回 true。
     *
     * 一次性语义：行在返回前已被删除并写 `expired` 审计，因此同一行只可能
     * 在这里被返回一次；后续打开/切会话再扫只剩审计，不会重复提示。
     */
    internal fun purgeExpiredNotices(context: Context, sessionId: String): Boolean =
        purgeExpiredRows(context, sessionId, clock(), NOTICE_WINDOW_MS)

    private fun purgeExpiredRows(
        context: Context,
        sessionId: String,
        now: Long,
        noticeWindow: Long,
    ): Boolean {
        val ownerUserId = ownerProvider(context)
        if (ownerUserId.isBlank() || sessionId.isBlank()) return false
        return runCatching {
            LocalAiRoomAccess.onDb {
                val database = databaseProvider(context)
                val dao = database.agentPendingApprovalDao()
                val rows = dao.expired(ownerUserId, sessionId, now)
                var noticed = false
                rows.forEach { row ->
                    if (dao.deleteById(ownerUserId, row.id) > 0) {
                        writeAudit(database, ownerUserId, row.sessionId, row.id, row.toolName, REASON_EXPIRED, row.createdAt)
                        if (now - row.expiresAt <= noticeWindow) {
                            noticed = true
                        }
                    }
                }
                noticed
            }
        }.getOrDefault(false)
    }

    /** 换账号 / 登出：删掉该账号所有待审批行。 */
    fun clearForUser(context: Context, ownerUserId: String): Int {
        MaodouAgentService.pendingApproval.value = null
        if (MaodouAgentService.ballState.value == BallState.PENDING_APPROVAL) {
            MaodouAgentService.ballState.value = BallState.IDLE
        }
        if (ownerUserId.isBlank()) return 0
        return runCatching {
            LocalAiRoomAccess.onDb {
                databaseProvider(context).agentPendingApprovalDao().deleteForUserBlocking(ownerUserId)
            }
        }.getOrDefault(0)
    }

    fun clearForSession(context: Context, sessionId: String): Int {
        val ownerUserId = ownerProvider(context)
        if (ownerUserId.isBlank() || sessionId.isBlank()) return 0
        return runCatching {
            LocalAiRoomAccess.onDb {
                databaseProvider(context).agentPendingApprovalDao()
                    .deleteForSessionBlocking(ownerUserId, sessionId)
            }
        }.getOrDefault(0)
    }

    /** 正常批准：删行；不写审计（执行结果已有工具回执）。 */
    fun recordApproved(context: Context, pending: PendingAgentApproval) {
        val ownerUserId = ownerProvider(context)
        if (ownerUserId.isBlank()) return
        runCatching {
            LocalAiRoomAccess.onDb {
                databaseProvider(context).agentPendingApprovalDao()
                    .deleteById(ownerUserId, pending.call.id)
            }
        }
    }

    private fun settle(context: Context, id: String, toolName: String, reason: String): Boolean {
        val ownerUserId = ownerProvider(context)
        if (ownerUserId.isBlank()) return false
        return runCatching {
            LocalAiRoomAccess.onDb {
                val database = databaseProvider(context)
                val dao = database.agentPendingApprovalDao()
                val row = dao.byId(ownerUserId, id)
                dao.deleteById(ownerUserId, id)
                val alreadyAudited = database.agentToolAuditDao()
                    .countByReasonBlocking(ownerUserId, id.take(120), reason) > 0
                if (!alreadyAudited) {
                    writeAudit(
                        database = database,
                        ownerUserId = ownerUserId,
                        sessionId = row?.sessionId ?: MaodouAgentService.currentSessionId.value,
                        id = id,
                        toolName = toolName,
                        reason = reason,
                        createdAt = row?.createdAt ?: clock(),
                    )
                }
                !alreadyAudited
            }
        }.getOrDefault(false)
    }

    private fun discard(context: Context, ownerUserId: String, id: String) {
        runCatching {
            LocalAiRoomAccess.onDb {
                databaseProvider(context).agentPendingApprovalDao().deleteById(ownerUserId, id)
            }
        }
    }

    private fun writeAudit(
        database: AppDatabase,
        ownerUserId: String,
        sessionId: String?,
        id: String,
        toolName: String,
        reason: String,
        createdAt: Long,
    ) {
        database.agentToolAuditDao().insertBlocking(
            AgentToolAuditEntity(
                ownerUserId = ownerUserId,
                toolName = toolName,
                chatId = id.take(120),
                sessionId = sessionId,
                resultCount = 0,
                createdAt = createdAt,
                reason = reason,
            )
        )
    }
}
