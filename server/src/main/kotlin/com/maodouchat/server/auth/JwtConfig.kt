package com.maodouchat.server.auth

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.auth0.jwt.interfaces.DecodedJWT
import com.auth0.jwt.interfaces.Payload
import com.auth0.jwt.interfaces.JWTVerifier
import com.maodouchat.server.config.ServerConfig
import java.util.Date
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * 进程内 HMAC 验签次数（access + admin 合计）。
 *
 * 用于两条真实用途：`/health/metrics` 的运行时 gauge，以及
 * 「一个请求只验一次签」的回归守卫（限流器 + authenticate 双验签是实测过的 12% 开销）。
 */
internal object JwtSignatureVerifications {
    private val total = AtomicLong()

    internal fun record() {
        total.incrementAndGet()
    }

    fun count(): Long = total.get()
}

object JwtConfig {
    private const val ISSUER = "maodouchat"
    private const val CLAIM_TOKEN_VERSION = "token_version"
    private const val CLAIM_TOKEN_USE = "token_use"
    private const val CLAIM_AUTH_SESSION_ID = "auth_session_id"
    private const val CLAIM_SCOPE = "scope"
    private const val TOKEN_USE_ADMIN = "admin_session"
    const val VALIDITY_MS = 15L * 60 * 1000 // 15 分钟，配合 refresh token 轮换
    const val ADMIN_VALIDITY_MS = 5L * 60 * 1000 // 管理后台高权限短会话

    private val algorithm = Algorithm.HMAC256(ServerConfig.jwtSecret)

    private val delegateVerifier: JWTVerifier = JWT.require(algorithm)
        .withIssuer(ISSUER)
        .build()

    /**
     * 已验签 token 的进程内缓存（token 原文 → DecodedJWT）。
     *
     * 签名校验是 (token, secret) 的纯函数，客户端在 15 分钟有效期内会拿同一个 access token
     * 打几百次请求；每请求重做 Base64 + Jackson 解析 + HMAC 是 JFR 里最大的单点 CPU
     * （修完「每请求只验一次」后仍占 ~20%）。这里按 token 原文命中缓存，命中时不重做验签。
     *
     * 安全边界：
     * - 过期 token 绝不进缓存（只缓存 `exp > now + 1s` 的结果），命中时再判一次 exp，
     *   所以缓存不会让过期凭证多活一秒。
     * - 篡改/签名错误永远不进缓存（异常路径）；
     * - 吊销/封禁/会话版本仍由 `isAccessTokenAllowed` 每请求查库，与缓存无关；
     * - 容量有上限，满则整体清空（只会降低命中率，不会无界增长内存）。
     */
    private const val VERIFIED_TOKEN_CACHE_MAX = 4096
    private const val VERIFIED_TOKEN_CACHE_SKEW_MS = 1_000L
    private val verifiedTokens = ConcurrentHashMap<String, DecodedJWT>()

    /** 验签入口：所有调用方（限流器、原生 provider、管理员 provider）都经过这里计数。 */
    val verifier: JWTVerifier = object : JWTVerifier {
        override fun verify(token: String): DecodedJWT {
            val now = System.currentTimeMillis()
            verifiedTokens[token]?.let { cached ->
                if (isCacheFresh(cached, now)) return cached
                verifiedTokens.remove(token, cached)
            }
            JwtSignatureVerifications.record()
            val decoded = delegateVerifier.verify(token)
            if (isCacheFresh(decoded, now)) {
                if (verifiedTokens.size >= VERIFIED_TOKEN_CACHE_MAX) verifiedTokens.clear()
                verifiedTokens[token] = decoded
            }
            return decoded
        }

        override fun verify(jwt: DecodedJWT): DecodedJWT {
            JwtSignatureVerifications.record()
            return delegateVerifier.verify(jwt)
        }
    }

    /** 只缓存离过期还有余量的凭证；`resolveOrNull` 保证过期/无 exp 的 token 不被缓存。 */
    private fun isCacheFresh(decoded: DecodedJWT, nowMs: Long): Boolean =
        decoded.expiresAt?.time?.let { it > nowMs + VERIFIED_TOKEN_CACHE_SKEW_MS } ?: false

    fun generateToken(userId: String, tokenVersion: Long = 0): String =
        generateAccessToken(userId, tokenVersion).token

    fun generateAccessToken(
        userId: String,
        tokenVersion: Long = 0,
        authSessionId: String? = null,
        scopes: Collection<String>? = null
    ): AccessToken {
        val expiresAt = System.currentTimeMillis() + VALIDITY_MS
        val builder = JWT.create()
            .withIssuer(ISSUER)
            .withSubject(userId)
            .withJWTId(UUID.randomUUID().toString())
            .withClaim(CLAIM_TOKEN_VERSION, tokenVersion)
            .withIssuedAt(Date())
            .withExpiresAt(Date(expiresAt))
        authSessionId?.takeIf { it.isNotBlank() }?.let {
            builder.withClaim(CLAIM_AUTH_SESSION_ID, it)
        }
        // MCP 工具级 scope：不传 = 兼容旧 token（视为全量只读），传空集合 = 显式无权限。
        scopes?.let { builder.withClaim(CLAIM_SCOPE, it.joinToString(" ")) }
        val token = builder.sign(algorithm)
        return AccessToken(token, expiresAt)
    }

    fun accessTokenExpiresAt(): Long = System.currentTimeMillis() + VALIDITY_MS

    fun generateAdminToken(userId: String, tokenVersion: Long = 0, issuedAtMs: Long = System.currentTimeMillis()): String {
        return JWT.create()
            .withIssuer(ISSUER)
            .withAudience("maodouchat-admin")
            .withSubject(userId)
            .withJWTId(UUID.randomUUID().toString())
            .withClaim(CLAIM_TOKEN_VERSION, tokenVersion)
            .withClaim(CLAIM_TOKEN_USE, TOKEN_USE_ADMIN)
            .withIssuedAt(Date(issuedAtMs))
            .withExpiresAt(Date(issuedAtMs + ADMIN_VALIDITY_MS))
            .sign(algorithm)
    }

    fun adminTokenExpiresAt(issuedAtMs: Long): Long = issuedAtMs + ADMIN_VALIDITY_MS

    fun isAdminSession(payload: Payload): Boolean =
        payload.getClaim(CLAIM_TOKEN_USE).asString() == TOKEN_USE_ADMIN

    fun tokenVersion(payload: Payload): Long = payload.getClaim(CLAIM_TOKEN_VERSION).asLong() ?: 0

    fun authSessionId(payload: Payload): String? =
        payload.getClaim(CLAIM_AUTH_SESSION_ID).asString()?.takeIf { it.isNotBlank() }

    /** `scope` claim：不存在返回 null（旧 token），存在则按 OAuth 空格分隔解析（空串 = 空集合）。 */
    fun scopeClaim(payload: Payload): Set<String>? {
        val claim = payload.getClaim(CLAIM_SCOPE)
        runCatching { claim.asString() }.getOrNull()?.let { return parseScopes(it) }
        runCatching { claim.asList(String::class.java) }.getOrNull()
            ?.let { values -> return values.flatMap(::parseScopes).toSet() }
        return null
    }

    private fun parseScopes(raw: String): Set<String> =
        raw.split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .toSet()

    fun verifyToken(token: String): DecodedJWT? {
        return try {
            verifier.verify(token)
        } catch (e: Exception) {
            null
        }
    }

    fun getUserIdFromToken(token: String): String? {
        return verifyToken(token)?.subject
    }
}
