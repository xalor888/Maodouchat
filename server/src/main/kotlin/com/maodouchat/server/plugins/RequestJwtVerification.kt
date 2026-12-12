package com.maodouchat.server.plugins

import com.auth0.jwt.interfaces.DecodedJWT
import com.maodouchat.server.auth.JwtConfig
import io.ktor.http.HttpHeaders
import io.ktor.server.application.ApplicationCall
import io.ktor.util.AttributeKey
import java.util.concurrent.atomic.AtomicLong

/**
 * 每请求验签结果复用。
 *
 * 限流在 `ApplicationCallPipeline.Plugins` 阶段就要拿到 JWT subject（按用户分桶），
 * 而 `authenticate { }` 在路由解析阶段才跑，于是同一个请求的 access token 会被
 * HMAC-SHA256 验签两次。这里把限流器验签成功的结果挂到 call 上，认证插件只读复用。
 *
 * 只缓存**验签成功**的结果：失败/过期/篡改的 token 不进缓存，认证插件仍走完整流程，
 * 挑战与 401 文案逐字不变。
 */
private val verifiedAccessTokenKey =
    AttributeKey<VerifiedAccessToken>("MaodouchatVerifiedAccessToken")

internal class VerifiedAccessToken(
    /** 原样的 Authorization 头；只有完全相同的头才复用，避免解析口径差异带来放松。 */
    val rawHeader: String,
    val decoded: DecodedJWT,
)

/**
 * `parseAuthorizationHeader` 的调用次数（只统计 access provider 的兜底路径）。
 *
 * 与 [com.maodouchat.server.auth.JwtSignatureVerifications] 同样的用途：把「同一请求不重复
 * 解析 Authorization」变成可断言的计数，而不是只靠 JFR 采样。
 */
internal object AuthorizationHeaderParses {
    private val total = AtomicLong()

    internal fun record() {
        total.incrementAndGet()
    }

    fun count(): Long = total.get()
}

/** 限流器入口：验一次签名并记在 call 上，同请求内后续调用直接命中。 */
internal fun ApplicationCall.verifyAccessTokenOnce(rawHeader: String, token: String): DecodedJWT? {
    attributes.getOrNull(verifiedAccessTokenKey)?.let { cached ->
        if (cached.rawHeader == rawHeader) return cached.decoded
    }
    val decoded = JwtConfig.verifyToken(token) ?: return null
    attributes.put(verifiedAccessTokenKey, VerifiedAccessToken(rawHeader, decoded))
    return decoded
}

/** 认证插件入口：只读复用，不在这里验签（未命中时由调用方走原生 JWT provider）。 */
internal fun ApplicationCall.cachedVerifiedAccessToken(rawHeader: String): VerifiedAccessToken? =
    attributes.getOrNull(verifiedAccessTokenKey)
        ?.takeIf { it.rawHeader == rawHeader }

/** 当前请求的原始 Authorization 头（与 Ktor 解析用的是同一个取值口径）。 */
internal fun ApplicationCall.authorizationHeaderOrNull(): String? =
    request.headers[HttpHeaders.Authorization]
