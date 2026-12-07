package com.maodouchat.server.repository

// access token 准入校验簇：版本/封禁/会话/吊销综合判定（原 AuthTokenAccess 扩展按域拆出，零行为改动）。

import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.db.AuthSessions
import com.maodouchat.server.db.RevokedAccessTokens
import com.maodouchat.server.db.Users
import org.jetbrains.exposed.sql.Exists
import org.jetbrains.exposed.sql.Expression
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.selectAll

/** WS 会话复检结论：一次查询同时拿到「为什么失效」，不再补两次 SELECT。 */
internal enum class WsSessionVerdict { ALLOWED, EXPIRED, ACCOUNT_DELETED, SUSPENDED, INVALID }

internal data class WsSessionGuard(
    val verdict: WsSessionVerdict,
    val suspendedUntil: Long = 0L,
)

/**
 * access token 准入判定：一条 SQL 同时取用户状态与会话/吊销的 EXISTS 子查询。
 *
 * 这里是每个已认证请求的必经路径（限流之后、路由之前）。此前是 1-3 条独立查询：
 * users 行、可选 auth_sessions、可选 revoked_access_tokens。H2 进程内多几次往返只是
 * 微秒级，Postgres 生产则是多次网络往返 + 多次解析/绑定，JFR 里
 * `isAccessTokenAllowed` 占到 11.7%（最深用户帧）。
 *
 * 改法：会话有效性与 token 吊销都是**与用户行无关**的 EXISTS 子查询（只引用绑定参数），
 * 放进同一条 SELECT 的投影里。拒绝顺序与旧实现逐字一致：用户不存在/已删除 → 封禁中 →
 * 版本不符 → 会话不活跃 → token 已吊销。EXISTS 为 false 时含义与旧代码「查不到行」相同。
 */
suspend fun AuthTokenRepository.isAccessTokenAllowed(
    userId: String,
    tokenVersion: Long,
    tokenId: String?,
    authSessionId: String? = null,
    requireAuthSession: Boolean = false
): Boolean {
    if (requireAuthSession && authSessionId.isNullOrBlank()) return false
    return serverTransaction {
        val row = loadSessionRow(userId, tokenId, authSessionId) ?: return@serverTransaction false
        if (row.deletedAt != null) return@serverTransaction false
        // 封禁期内拒绝一切 access token（含封禁前签发、刷新竞态新发的）
        if (row.suspendedUntil > System.currentTimeMillis()) return@serverTransaction false
        if (row.accessTokenVersion != tokenVersion) return@serverTransaction false
        if (row.sessionActive == false) return@serverTransaction false
        if (row.tokenRevoked == true) return@serverTransaction false
        true
    }
}

/**
 * WS 空闲复检（watchdog）：原来 30 秒一轮 3 条 SELECT（token 准入 + 用户是否存在 + 封禁到期），
 * 现在一条 Users 主键查询带 auth_sessions / revoked_access_tokens 两个 EXISTS 子查询，同时返回
 * 失效原因。access token 已过期是纯内存比较，0 次查询。
 *
 * 关闭原因依赖 suspendedUntil 的**真实值**：只有 > now 才算封禁中。注意 `getSuspendedUntil`
 * 会把过期值归一成 0，所以合并查询必须自己跟 now 比较，不能照抄「> 0 即封禁」。
 */
internal suspend fun AuthTokenRepository.checkWsSession(
    userId: String,
    tokenVersion: Long,
    tokenId: String?,
    authSessionId: String?,
    accessExpiresAtMs: Long,
    now: Long = System.currentTimeMillis(),
): WsSessionGuard {
    if (accessExpiresAtMs > 0L && accessExpiresAtMs <= now) {
        return WsSessionGuard(WsSessionVerdict.EXPIRED)
    }
    if (authSessionId.isNullOrBlank()) return WsSessionGuard(WsSessionVerdict.INVALID)
    return serverTransaction {
        val row = loadSessionRow(userId, tokenId, authSessionId)
            ?: return@serverTransaction WsSessionGuard(WsSessionVerdict.ACCOUNT_DELETED)
        when {
            row.deletedAt != null -> WsSessionGuard(WsSessionVerdict.ACCOUNT_DELETED)
            row.suspendedUntil > now -> WsSessionGuard(WsSessionVerdict.SUSPENDED, row.suspendedUntil)
            row.accessTokenVersion != tokenVersion -> WsSessionGuard(WsSessionVerdict.INVALID)
            row.sessionActive == false -> WsSessionGuard(WsSessionVerdict.INVALID)
            row.tokenRevoked == true -> WsSessionGuard(WsSessionVerdict.INVALID)
            else -> WsSessionGuard(WsSessionVerdict.ALLOWED)
        }
    }
}

private class SessionRow(
    val accessTokenVersion: Long,
    val suspendedUntil: Long,
    val deletedAt: Long?,
    val sessionActive: Boolean?,
    val tokenRevoked: Boolean?,
)

/** 一条 SELECT：用户状态 + 可选会话有效性与 token 吊销的 EXISTS 投影。 */
private fun loadSessionRow(userId: String, tokenId: String?, authSessionId: String?): SessionRow? {
    val sessionActive = authSessionId?.takeIf { it.isNotBlank() }?.let { sessionId ->
        Exists(
            AuthSessions.selectAll().where {
                (AuthSessions.id eq sessionId) and
                    (AuthSessions.userId eq userId) and
                    AuthSessions.revokedAt.isNull()
            }
        )
    }
    val revoked = tokenId?.takeIf { it.isNotBlank() }?.let { id ->
        Exists(RevokedAccessTokens.selectAll().where { RevokedAccessTokens.tokenId eq id })
    }
    val columns = buildList<Expression<*>>(3 + (if (sessionActive != null) 1 else 0) + (if (revoked != null) 1 else 0)) {
        add(Users.accessTokenVersion)
        add(Users.suspendedUntil)
        add(Users.deletedAt)
        sessionActive?.let(::add)
        revoked?.let(::add)
    }
    val row = Users.select(columns)
        .where { Users.id eq userId }
        .firstOrNull()
        ?: return null
    return SessionRow(
        accessTokenVersion = row[Users.accessTokenVersion],
        suspendedUntil = row[Users.suspendedUntil],
        deletedAt = row[Users.deletedAt],
        sessionActive = sessionActive?.let { row[it] },
        tokenRevoked = revoked?.let { row[it] },
    )
}
