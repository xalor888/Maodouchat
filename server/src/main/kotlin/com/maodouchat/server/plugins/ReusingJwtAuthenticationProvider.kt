package com.maodouchat.server.plugins

import com.auth0.jwt.exceptions.JWTVerificationException
import com.maodouchat.server.auth.JwtConfig
import io.ktor.http.auth.HttpAuthHeader
import io.ktor.http.auth.parseAuthorizationHeader
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.AuthenticationContext
import io.ktor.server.auth.AuthenticationFailedCause
import io.ktor.server.auth.AuthenticationProvider
import io.ktor.server.auth.Principal
import io.ktor.server.auth.jwt.JWTCredential
import kotlin.coroutines.cancellation.CancellationException

/**
 * access token 认证 provider：命中「限流器已验签」的结果时直接复用，避免同一请求二次
 * HMAC 校验；未命中（限流跳过的路径、无效/过期/篡改 token）时按 Ktor 原生 JWT provider
 * 的同一口径验签（`HttpAuthHeader.Single` + Bearer scheme + verifier + validate）。
 *
 * 失败语义与原生 provider 逐项对齐：
 * - 没有 Authorization 头 → `NoCredentials`
 * - token 解析/验签失败、validate 返回 null → `InvalidCredentials`
 * - validate 抛异常 → `Error`
 * 三种情况最终都由同一个 challenge 回调输出 401「Token 无效或已过期」，且通过
 * `context.challenge` 注册（而不是直接 respond），所以 `authenticate("auth-jwt", "admin-jwt")`
 * 的多 provider 回退行为不变。
 */
internal class ReusingJwtAuthenticationProvider(
    private val providerName: String,
    private val validateCredential: suspend (ApplicationCall, JWTCredential) -> Principal?,
    private val respondUnauthorized: suspend (ApplicationCall) -> Unit,
) : AuthenticationProvider(ProviderConfig(providerName)) {

    override suspend fun onAuthenticate(context: AuthenticationContext) {
        val call = context.call
        // 只取一次头：下面的复用判定与兜底解析都用同一个原文。
        val rawHeader = call.authorizationHeaderOrNull()
        if (rawHeader == null) {
            challenge(context, AuthenticationFailedCause.NoCredentials)
            return
        }
        val principal = try {
            // 限流器已按 Bearer + token68 口径解析并验签：这里不再走 parseAuthorizationHeader
            // （它的 token68 正则逐字符回调，在 JFR 里占 7%）。
            val cached = call.cachedVerifiedAccessToken(rawHeader)
            if (cached != null) {
                validateCredential(call, JWTCredential(cached.decoded))
            } else {
                verifyAndValidate(call, rawHeader)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (cause: Exception) {
            challenge(context, AuthenticationFailedCause.Error(cause.message ?: cause.javaClass.simpleName))
            return
        }
        if (principal != null) {
            context.principal(providerName, principal)
        } else {
            challenge(context, AuthenticationFailedCause.InvalidCredentials)
        }
    }

    /** 与 Ktor 2.3.7 `JWTUtilsKt.verifyAndValidate` 同口径：Single + Bearer 才取 blob。 */
    private suspend fun verifyAndValidate(call: ApplicationCall, rawHeader: String): Principal? {
        val token = parseAuthHeaderOrNull(rawHeader)
            ?.let { it as? HttpAuthHeader.Single }
            ?.takeIf { it.authScheme.equals("Bearer", ignoreCase = true) }
            ?.blob
            ?: return null
        val decoded = try {
            JwtConfig.verifier.verify(token)
        } catch (_: JWTVerificationException) {
            return null
        }
        return validateCredential(call, JWTCredential(decoded))
    }

    /** 与 Ktor 2.3.7 `JWTUtilsKt.parseAuthorizationHeaderOrNull` 同口径：畸形头按无效处理。 */
    private fun parseAuthHeaderOrNull(rawHeader: String): HttpAuthHeader? {
        AuthorizationHeaderParses.record()
        return try {
            parseAuthorizationHeader(rawHeader)
        } catch (_: Exception) {
            null
        }
    }

    private fun challenge(context: AuthenticationContext, cause: AuthenticationFailedCause) {
        context.challenge(ChallengeKey, cause) { challenge, call ->
            respondUnauthorized(call)
            if (!challenge.completed) challenge.complete()
        }
    }

    private class ProviderConfig(name: String) : AuthenticationProvider.Config(name)

    private companion object {
        /** 挑战去重键：与原生 provider 的 JWTAuthKey 同样只在本 provider 内使用。 */
        val ChallengeKey = Any()
    }
}
