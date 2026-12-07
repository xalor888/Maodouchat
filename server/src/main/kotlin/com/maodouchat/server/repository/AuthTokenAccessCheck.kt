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
            ?: return@serverTransaction false
        if (row[Users.deletedAt] != null) return@serverTransaction false
        // 封禁期内拒绝一切 access token（含封禁前签发、刷新竞态新发的）
        if (row[Users.suspendedUntil] > System.currentTimeMillis()) return@serverTransaction false
        if (row[Users.accessTokenVersion] != tokenVersion) return@serverTransaction false
        if (sessionActive != null && !row[sessionActive]) return@serverTransaction false
        if (revoked != null && row[revoked]) return@serverTransaction false
        true
    }
}
