package com.maodouchat.server.repository

data class SessionCompromised(val userId: String, val sessionId: String) : RotateRefreshResult()

/**
 * refresh 被拒的四种成因（2026-11-30 W26）。
 *
 * 此前所有成因都塌缩成同一个 `InvalidToken` + 一行 `refresh rejected: invalid_token`，
 * 于是「一次 401 → 客户端 purge 整个会话 → 后续全部 401」的 401 风暴**无法定位**：
 * 看日志只知道"token 无效"，不知道是"查不到这枚 token"、"这枚 token 已被消费过"、
 * "token 过期"还是"会话已被吊销"。现在每种成因各带一个稳定 code，**只打非成功路径**。
 */
enum class InvalidTokenReason(val code: String) {
    /** A：库里查不到这枚 refresh token（不存在 / 已被清理 / 被并发轮换掉）。 */
    TOKEN_NOT_FOUND("token_not_found"),

    /** B：这枚 refresh token 已经被消费过，而它所属的 auth session 也已经死了。 */
    TOKEN_ALREADY_USED("token_already_used"),

    /** C：这枚 refresh token 已过 TTL。 */
    TOKEN_EXPIRED("token_expired"),

    /** D：auth session 已被吊销/删除（会话级失效，token 本身还没过期也没被消费）。 */
    SESSION_REVOKED("session_revoked"),
}

data class InvalidToken(
    val reason: InvalidTokenReason,
    val userId: String? = null,
    val sessionId: String? = null,
) : RotateRefreshResult()

data object UserSuspended : RotateRefreshResult()
data object UserMissing : RotateRefreshResult()
