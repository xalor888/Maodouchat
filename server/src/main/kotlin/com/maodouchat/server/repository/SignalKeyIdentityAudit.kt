package com.maodouchat.server.repository

// 身份不一致审计簇：原 SignalKeyBundles 顶层声明按域拆出的簇（同包调用，零行为改动）。
import com.maodouchat.server.db.AuthSessions
import com.maodouchat.server.db.RefreshTokens
import com.maodouchat.server.service.IdentitySecurityEventPolicy
import com.maodouchat.server.service.IdentitySecurityEventRecorder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update

/**
 * 同槽身份不一致后的处置结果。
 */
internal enum class IdentityMismatchOutcome {
    /** 单次不一致：已审计，已确认会话的槽位绑定保持不动。 */
    SLOT_RETAINED,

    /** 连续不一致达到阈值：会话已被吊销（防劫持）。 */
    SESSION_REVOKED,
}

/**
 * B03：同槽身份不一致 → 审计事件 + **保留槽位绑定**；连续 N 次才吊销 auth session。
 * 必须在已持有用户行锁的事务内调用。
 *
 * ## 为什么不再「一次就吊销」（W26，2026-11-30）
 *
 * 1. 吊销会话会**彻底堵死客户端的自愈路径**：客户端的重传用的还是那枚已被吊销的
 *    session，服务端于是一直回会话冲突，客户端只能清掉本地加密库重来——于是一次身份
 *    不一致被放大成「整台设备登出 + 后续全部 401」的 401 风暴。
 * 2. 自动释放槽位绑定会让一次后台补 key 的 identity 冲突把**已确认会话**改绑到新槽位；
 *    新槽位默认 PENDING，随后所有 v2 接口都回 `DEVICE_NOT_READY`。已确认会话必须保留
 *    原绑定，冲突方自己失败，不能把正常设备拖下水。
 *
 * ## 安全保证没有放松
 *
 * - 不一致一律**检出并审计**（`ACTION_MISMATCH`，动作码与 detail 格式不变）；
 * - 服务端已有的 identity **绝不被覆盖**（由 `existingIdentity != identityKey` 检查独立保证，
 *   与吊销与否无关）；
 * - 已确认 session 的 `signalDeviceId` **不被这次冲突清空**；
 * - 同一 session **连续** [IdentitySecurityEventPolicy.MAX_CONSECUTIVE_IDENTITY_MISMATCHES] 次
 *   不一致（中间没有一次成功上传）才吊销会话——反复撞同一个槽位的劫持者仍会被吊销；
 * - 是否吊销依然由 [IdentitySecurityEventPolicy.shouldRevokeAuthSessionOnMismatch] 决定。
 */
internal fun recordIdentityMismatchAndEscalateSessionInTx(
    userId: String,
    deviceId: Int,
    authSessionId: String,
) : IdentityMismatchOutcome {
    val now = System.currentTimeMillis()
    IdentitySecurityEventRecorder.recordInTx(
        userId = userId,
        action = IdentitySecurityEventPolicy.ACTION_MISMATCH,
        detail = IdentitySecurityEventPolicy.mismatchDetail(deviceId, authSessionId),
        nowMs = now,
    )
    val sessionRow = AuthSessions.selectAll()
        .where { AuthSessions.id eq authSessionId }
        .firstOrNull()
    val consecutive = (sessionRow?.getOrNull(AuthSessions.identityMismatchCount) ?: 0) + 1
    AuthSessions.update({ AuthSessions.id eq authSessionId }) {
        it[identityMismatchCount] = consecutive
        it[updatedAt] = now
    }
    if (
        consecutive >= IdentitySecurityEventPolicy.MAX_CONSECUTIVE_IDENTITY_MISMATCHES &&
        IdentitySecurityEventPolicy.shouldRevokeAuthSessionOnMismatch()
    ) {
        AuthSessions.update({ AuthSessions.id eq authSessionId }) {
            it[revokedAt] = now
            it[updatedAt] = now
        }
        RefreshTokens.update({ RefreshTokens.sessionId eq authSessionId }) {
            it[revokedAt] = now
        }
        return IdentityMismatchOutcome.SESSION_REVOKED
    }
    return IdentityMismatchOutcome.SLOT_RETAINED
}

/**
 * 成功上传后清零连续不一致计数——「连续」的定义就是中间没有一次成功上传。
 */
internal fun resetIdentityMismatchCountInTx(
    authSessionId: String,
    now: Long = System.currentTimeMillis(),
) {
    AuthSessions.update({ AuthSessions.id eq authSessionId }) {
        it[identityMismatchCount] = 0
        it[updatedAt] = now
    }
}
