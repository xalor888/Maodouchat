package com.maodouchat.server.plugins

import com.maodouchat.server.auth.OidcProviderError
import com.maodouchat.server.auth.OidcProviderMetadata
import com.maodouchat.server.auth.OidcProviderResult
import com.maodouchat.server.auth.oidcGenerateCodeVerifier
import com.maodouchat.server.auth.oidcGenerateNonce
import com.maodouchat.server.auth.oidcGenerateState
import com.maodouchat.server.auth.oidcPkceChallenge
import com.maodouchat.server.auth.oidcSanitizeRedirectTo
import com.maodouchat.server.auth.oidcSha256Hex
import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.OidcAuthRepository
import com.maodouchat.server.repository.OidcLoginMode
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

private const val OIDC_START_RATE_LIMIT_PER_MINUTE = 20
private const val OIDC_LOGIN_STATE_EXPIRES_IN_SECONDS = OidcAuthRepository.DEFAULT_STATE_TTL_MS / 1000L

internal fun Route.configureOidcStartRoutes(
    oidcStartRateLimiter: BoundedRateLimiter,
    oidcAuthRepo: OidcAuthRepository,
    discover: suspend () -> OidcProviderResult<OidcProviderMetadata>,
) {
    get("/api/auth/oidc/status") {
        call.respond(
            buildJsonObject {
                put("enabled", ServerConfig.oidcEnabled)
                put("registrationAllowed", ServerConfig.oidcAllowRegistration)
            },
        )
    }

    post("/api/auth/oidc/start") {
        if (!ServerConfig.oidcEnabled) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("第三方登录未启用"))
            return@post
        }
        if (!oidcStartRateLimiter.acquire(call.remoteHost(), maxPerMinute = OIDC_START_RATE_LIMIT_PER_MINUTE)) {
            call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("请求过于频繁，请稍后再试"))
            return@post
        }

        val redirectTo = parseOidcRedirectTo(call.receiveBoundedText(MAX_JSON_BODY_CHARS))
        if (redirectTo == null) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("请求体无效"))
            return@post
        }

        val clientId = ServerConfig.oidcClientId
        val redirectUri = ServerConfig.oidcRedirectUri
        if (clientId.isBlank() || redirectUri.isBlank()) {
            oidcRoutesLogger.warn("OIDC start rejected: clientId or redirectUri is blank")
            call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("第三方登录暂不可用"))
            return@post
        }

        val metadata = when (val result = discover()) {
            is OidcProviderResult.Ok -> result.value
            is OidcProviderResult.Failure -> {
                val err = result.error
                oidcRoutesLogger.warn("OIDC discovery failed: {}", err::class.simpleName)
                call.respond(mapOidcDiscoveryErrorStatus(err), ErrorResponse("第三方登录暂不可用"))
                return@post
            }
        }

        val state = oidcGenerateState()
        val nonce = oidcGenerateNonce()
        val codeVerifier = oidcGenerateCodeVerifier()
        val codeChallenge = oidcPkceChallenge(codeVerifier)
        oidcAuthRepo.createLoginState(
            stateHash = oidcSha256Hex(state),
            codeVerifier = codeVerifier,
            nonce = nonce,
            mode = OidcLoginMode.LOGIN,
            redirectTo = redirectTo,
        )

        val authorizationUrl = buildOidcAuthorizationUrl(
            authorizationEndpoint = metadata.authorizationEndpoint,
            clientId = clientId,
            redirectUri = redirectUri,
            scopes = ServerConfig.oidcScopes,
            state = state,
            codeChallenge = codeChallenge,
            nonce = nonce,
        )
        call.respond(
            buildJsonObject {
                put("ok", true)
                put("authorizationUrl", authorizationUrl)
                put("expiresInSeconds", OIDC_LOGIN_STATE_EXPIRES_IN_SECONDS)
            },
        )
    }
}

private fun parseOidcRedirectTo(rawBody: String?): String? {
    if (rawBody == null) return null
    if (rawBody.isBlank()) return "/"
    val parsed = try {
        routingJson.decodeFromString<JsonObject>(rawBody)
    } catch (_: Exception) {
        return null
    }
    val rawRedirect = when (val redirectElem = parsed["redirectTo"]) {
        null, JsonNull -> null
        is JsonPrimitive -> {
            if (!redirectElem.isString) return null
            redirectElem.contentOrNull
        }
        else -> return null
    }
    return oidcSanitizeRedirectTo(rawRedirect)
}

private fun mapOidcDiscoveryErrorStatus(error: OidcProviderError): HttpStatusCode =
    when (error) {
        is OidcProviderError.HttpStatus,
        is OidcProviderError.InvalidResponse,
        is OidcProviderError.IssuerMismatch,
        is OidcProviderError.ResponseTooLarge -> HttpStatusCode.BadGateway
        is OidcProviderError.Timeout,
        is OidcProviderError.NetworkError,
        is OidcProviderError.InvalidUrl,
        is OidcProviderError.InvalidRequest -> HttpStatusCode.ServiceUnavailable
    }
