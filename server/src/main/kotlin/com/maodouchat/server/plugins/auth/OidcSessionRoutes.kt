package com.maodouchat.server.plugins

import com.maodouchat.server.auth.oidcSha256Hex
import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.AuthTokenRepository
import com.maodouchat.server.repository.InactiveAuthSessionException
import com.maodouchat.server.repository.OidcAuthRepository
import com.maodouchat.server.repository.UnlinkIdentityResult
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.getById
import com.maodouchat.server.repository.getSuspendedUntil
import com.maodouchat.server.service.MfaService
import com.maodouchat.server.service.isTotpEnabled
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

private const val MAX_OIDC_PROVIDER_LENGTH = 64
private const val OIDC_EXCHANGE_RATE_LIMIT_PER_MINUTE = 20

internal fun Route.configureOidcSessionRoutes(
    oidcExchangeRateLimiter: BoundedRateLimiter,
    oidcAuthRepo: OidcAuthRepository,
    userRepo: UserRepository,
    authTokenRepo: AuthTokenRepository,
    clockMs: () -> Long,
) {
    post("/api/auth/oidc/exchange") {
        if (!ServerConfig.oidcEnabled) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("第三方登录未启用"))
            return@post
        }
        if (!oidcExchangeRateLimiter.acquire(call.remoteHost(), maxPerMinute = OIDC_EXCHANGE_RATE_LIMIT_PER_MINUTE)) {
            call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("请求过于频繁，请稍后再试"))
            return@post
        }

        val code = parseOidcExchangeCode(call.receiveBoundedText(MAX_JSON_BODY_CHARS))
        if (code == null) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("第三方登录失败", code = "OIDC_CODE_INVALID"))
            return@post
        }

        val userId = oidcAuthRepo.consumeExchangeCode(oidcSha256Hex(code), nowMs = clockMs())
        if (userId == null) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("第三方登录失败", code = "OIDC_CODE_INVALID"))
            return@post
        }

        val user = userRepo.getById(userId)
        if (user == null || userRepo.getSuspendedUntil(userId) > 0L) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("第三方登录失败"))
            return@post
        }
        // 本地 TOTP 是应用内第二因子：OIDC 登录不得绕过。P1 先 fail-closed，后续可加二步 totpCode 校验。
        if (MfaService().isTotpEnabled(userId)) {
            call.respond(HttpStatusCode.Forbidden, ErrorResponse("该账号启用了两步验证，请使用密码登录", code = "OIDC_TOTP_REQUIRED"))
            return@post
        }

        val authResponse = try {
            issueAuthResponse(user, authTokenRepo)
        } catch (_: InactiveAuthSessionException) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("第三方登录失败"))
            return@post
        }
        call.respond(authResponse)
    }

    authenticate("auth-jwt") {
        post("/api/auth/oidc/unlink") {
            val userId = call.requireUserId()
            val provider = parseOidcUnlinkProvider(call.receiveBoundedText(MAX_JSON_BODY_CHARS))
            if (provider == null) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("请求体无效"))
                return@post
            }

            when (oidcAuthRepo.unlinkIdentitySafely(provider, userId)) {
                UnlinkIdentityResult.Unlinked -> call.respond(
                    buildJsonObject {
                        put("ok", true)
                        put("unlinked", true)
                    },
                )
                UnlinkIdentityResult.NotLinked -> call.respond(
                    buildJsonObject {
                        put("ok", true)
                        put("unlinked", false)
                    },
                )
                UnlinkIdentityResult.LastLoginMethod -> call.respond(
                    HttpStatusCode.Conflict,
                    ErrorResponse("无法解绑最后一个登录方式", code = "OIDC_LAST_LOGIN_METHOD"),
                )
            }
        }
    }
}

private fun parseOidcExchangeCode(rawBody: String?): String? {
    if (rawBody.isNullOrBlank()) return null
    val parsed = try {
        routingJson.decodeFromString<JsonObject>(rawBody)
    } catch (_: Exception) {
        return null
    }
    val codeElem = parsed["code"]
    return (codeElem as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
}

private fun parseOidcUnlinkProvider(rawBody: String?): String? {
    if (rawBody == null) return null
    if (rawBody.isBlank()) return DEFAULT_OIDC_PROVIDER
    val parsed = try {
        routingJson.decodeFromString<JsonObject>(rawBody)
    } catch (_: Exception) {
        return null
    }
    return when (val providerElem = parsed["provider"]) {
        null, JsonNull -> DEFAULT_OIDC_PROVIDER
        is JsonPrimitive -> {
            if (!providerElem.isString) return null
            val value = providerElem.contentOrNull?.trim().orEmpty()
            if (value.isEmpty() || value.length > MAX_OIDC_PROVIDER_LENGTH) return null
            value
        }
        else -> null
    }
}
