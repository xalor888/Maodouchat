package com.maodouchat.server.plugins

import com.maodouchat.server.auth.OidcIdTokenVerificationResult
import com.maodouchat.server.auth.OidcProviderMetadata
import com.maodouchat.server.auth.OidcProviderResult
import com.maodouchat.server.auth.OidcTokenExchangeResult
import com.maodouchat.server.auth.OidcVerifiedIdentity
import com.maodouchat.server.auth.oidcGenerateState
import com.maodouchat.server.auth.oidcSha256Hex
import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.BindIdentityResult
import com.maodouchat.server.repository.OidcAuthRepository
import com.maodouchat.server.repository.OidcLoginMode
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.getById
import com.maodouchat.server.repository.getSuspendedUntil
import com.maodouchat.server.service.CredentialService
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.isRegistrationAllowed
import com.maodouchat.server.service.register
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

private const val OIDC_CALLBACK_RATE_LIMIT_PER_MINUTE = 20

private sealed interface CallbackUserResolution {
    data class Resolved(val userId: String) : CallbackUserResolution
    data object NotLinked : CallbackUserResolution
    data object BindFailed : CallbackUserResolution
}

internal fun Route.configureOidcCallbackRoutes(
    oidcCallbackRateLimiter: BoundedRateLimiter,
    oidcAuthRepo: OidcAuthRepository,
    userRepo: UserRepository,
    discover: suspend () -> OidcProviderResult<OidcProviderMetadata>,
    exchangeAuthorizationCode: suspend (code: String, codeVerifier: String) -> OidcTokenExchangeResult,
    verifyIdToken: suspend (idToken: String, expectedNonce: String) -> OidcIdTokenVerificationResult,
    clockMs: () -> Long,
) {
    get("/api/auth/oidc/callback") {
        if (!ServerConfig.oidcEnabled) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("第三方登录未启用"))
            return@get
        }
        if (!oidcCallbackRateLimiter.acquire(call.remoteHost(), maxPerMinute = OIDC_CALLBACK_RATE_LIMIT_PER_MINUTE)) {
            call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("请求过于频繁，请稍后再试"))
            return@get
        }

        val errorParam = call.request.queryParameters["error"]
        if (!errorParam.isNullOrBlank()) {
            // 上游拒绝时也顺手消费 state，避免该 state 在 TTL 内继续有效。
            call.request.queryParameters["state"]?.trim()?.takeIf { it.isNotEmpty() }?.let { staleState ->
                oidcAuthRepo.consumeLoginState(oidcSha256Hex(staleState), nowMs = clockMs())
            }
            oidcRoutesLogger.warn("OIDC callback returned provider error")
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("第三方登录失败"))
            return@get
        }
        val code = call.request.queryParameters["code"]?.trim()
        val state = call.request.queryParameters["state"]?.trim()
        if (code.isNullOrEmpty() || state.isNullOrEmpty()) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("缺少必要参数"))
            return@get
        }

        val consumed = oidcAuthRepo.consumeLoginState(oidcSha256Hex(state), nowMs = clockMs())
        if (consumed == null || consumed.mode != OidcLoginMode.LOGIN) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("第三方登录失败", code = "OIDC_STATE_INVALID"))
            return@get
        }

        if (discover() is OidcProviderResult.Failure) {
            oidcRoutesLogger.warn("OIDC callback discovery failed")
            call.respond(HttpStatusCode.BadGateway, ErrorResponse("第三方登录失败"))
            return@get
        }

        val exchanged = when (val result = exchangeAuthorizationCode(code, consumed.codeVerifier)) {
            is OidcTokenExchangeResult.Success -> result
            is OidcTokenExchangeResult.Failure -> {
                oidcRoutesLogger.warn("OIDC callback token exchange failed: {}", result.error::class.simpleName)
                call.respond(HttpStatusCode.BadGateway, ErrorResponse("第三方登录失败"))
                return@get
            }
        }

        val identity = when (val verified = verifyIdToken(exchanged.idToken, consumed.nonce)) {
            is OidcIdTokenVerificationResult.Ok -> verified.identity
            is OidcIdTokenVerificationResult.SignatureFailure -> {
                oidcRoutesLogger.warn("OIDC callback id_token signature failed: {}", verified.reason)
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("第三方登录失败"))
                return@get
            }
            is OidcIdTokenVerificationResult.ClaimsFailure -> {
                oidcRoutesLogger.warn("OIDC callback id_token claims failed: {}", verified.reason)
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("第三方登录失败"))
                return@get
            }
            is OidcIdTokenVerificationResult.ProviderError -> {
                oidcRoutesLogger.warn("OIDC callback id_token verification provider error: {}", verified.error::class.simpleName)
                call.respond(HttpStatusCode.BadGateway, ErrorResponse("第三方登录失败"))
                return@get
            }
        }

        if (!identity.emailVerified) {
            call.respond(HttpStatusCode.Forbidden, ErrorResponse("第三方登录失败", code = "OIDC_EMAIL_UNVERIFIED"))
            return@get
        }

        val userId = when (val resolution = resolveOidcCallbackUserId(oidcAuthRepo, identity, clockMs)) {
            is CallbackUserResolution.Resolved -> resolution.userId
            CallbackUserResolution.NotLinked -> {
                call.respond(HttpStatusCode.Forbidden, ErrorResponse("账号未绑定第三方登录", code = "OIDC_ACCOUNT_NOT_LINKED"))
                return@get
            }
            CallbackUserResolution.BindFailed -> {
                call.respond(HttpStatusCode.Forbidden, ErrorResponse("第三方登录失败"))
                return@get
            }
        }

        val user = userRepo.getById(userId)
        if (user == null || userRepo.getSuspendedUntil(userId) > 0L) {
            call.respond(HttpStatusCode.Forbidden, ErrorResponse("第三方登录失败"))
            return@get
        }

        val exchangeCode = oidcGenerateState()
        oidcAuthRepo.createExchangeCode(
            codeHash = oidcSha256Hex(exchangeCode),
            userId = user.id,
            // 用落定时刻计时：discover/exchange/verify 最坏可耗 ~30s，不能用进入回调时的 now。
            nowMs = clockMs(),
        )
        val redirectUrl = buildOidcCallbackRedirectUrl(consumed.redirectTo, exchangeCode)
        call.response.headers.append(HttpHeaders.Location, redirectUrl)
        call.respond(HttpStatusCode.Found)
    }
}

// 已绑定账号直接登录；未绑定时默认**绝不按邮箱合并已有账号**（防接管）。
// 仅当运维显式开启 OIDC_AUTO_LINK_VERIFIED_EMAIL=true 时，才把已验证邮箱匹配的既有账号自动绑定；
// 或当 OIDC_ALLOW_REGISTRATION=true 且全局允许注册、邮箱已验证且未被占用时创建全新账号。
private suspend fun resolveOidcCallbackUserId(
    oidcAuthRepo: OidcAuthRepository,
    identity: OidcVerifiedIdentity,
    clockMs: () -> Long,
): CallbackUserResolution {
    oidcAuthRepo.findIdentity(DEFAULT_OIDC_PROVIDER, identity.subject)?.let { linked ->
        return CallbackUserResolution.Resolved(linked.userId)
    }
    val verifiedEmail = identity.email?.takeIf { it.isNotBlank() } ?: return CallbackUserResolution.NotLinked
    if (ServerConfig.oidcAutoLinkVerifiedEmail) {
        val existing = oidcAuthRepo.findUserByVerifiedEmail(verifiedEmail)
        if (existing != null) {
            return when (
                oidcAuthRepo.bindIdentity(DEFAULT_OIDC_PROVIDER, identity.subject, existing.id, verifiedEmail, clockMs())
            ) {
                BindIdentityResult.Ok -> CallbackUserResolution.Resolved(existing.id)
                else -> CallbackUserResolution.BindFailed
            }
        }
    }
    val canRegister = ServerConfig.oidcAllowRegistration &&
        RuntimeConfigService.isRegistrationAllowed() &&
        !isRegistrationEmailDomainBlocked(verifiedEmail)
    if (!canRegister) return CallbackUserResolution.NotLinked

    val displayName = identity.name?.takeIf { it.isNotBlank() } ?: verifiedEmail.substringBefore('@')
    // 256-bit 随机密码（43 字节，低于 BCrypt 72 字节上限）：账号只能经 OIDC 登录或找回密码后设置。
    val randomPassword = oidcGenerateState()
    val created = CredentialService().register(name = displayName, email = verifiedEmail, password = randomPassword)
        ?: return CallbackUserResolution.NotLinked
    return when (
        oidcAuthRepo.bindIdentity(DEFAULT_OIDC_PROVIDER, identity.subject, created.id, verifiedEmail, clockMs())
    ) {
        BindIdentityResult.Ok -> CallbackUserResolution.Resolved(created.id)
        else -> CallbackUserResolution.BindFailed
    }
}
