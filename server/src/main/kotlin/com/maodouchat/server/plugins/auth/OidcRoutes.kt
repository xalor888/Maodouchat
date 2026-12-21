package com.maodouchat.server.plugins

import com.maodouchat.server.auth.OidcProviderClient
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import org.slf4j.LoggerFactory
import java.net.URLEncoder

private val oidcRoutesLogger = LoggerFactory.getLogger("OidcRoutes")
private const val OIDC_START_RATE_LIMIT_PER_MINUTE = 20
private const val OIDC_LOGIN_STATE_EXPIRES_IN_SECONDS = OidcAuthRepository.DEFAULT_STATE_TTL_MS / 1000L

private data class ServerOidcClientKey(
    val issuer: String,
    val clientId: String,
    val clientSecret: String,
    val redirectUri: String,
    val scopes: String,
) {
    override fun toString(): String =
        "ServerOidcClientKey(issuer=$issuer, clientId=$clientId, clientSecret=[REDACTED], redirectUri=$redirectUri)"
}

private val serverOidcClientLock = Any()

@Volatile
private var cachedServerOidcClient: Pair<ServerOidcClientKey, OidcProviderClient>? = null

private fun currentServerOidcClient(): OidcProviderClient? {
    if (!ServerConfig.oidcConfigured()) return null
    val key = ServerOidcClientKey(
        issuer = ServerConfig.oidcIssuer,
        clientId = ServerConfig.oidcClientId,
        clientSecret = ServerConfig.oidcClientSecret,
        redirectUri = ServerConfig.oidcRedirectUri,
        scopes = ServerConfig.oidcScopes,
    )
    cachedServerOidcClient?.let { (cachedKey, client) ->
        if (cachedKey == key) return client
    }
    return synchronized(serverOidcClientLock) {
        cachedServerOidcClient?.let { (cachedKey, client) ->
            if (cachedKey == key) return client
        }
        val client = OidcProviderClient.fromServerConfig()
        cachedServerOidcClient = key to client
        client
    }
}

private suspend fun discoverOidcFromServerConfig(): OidcProviderResult<OidcProviderMetadata> =
    withContext(Dispatchers.IO) {
        val client = try {
            currentServerOidcClient()
        } catch (_: IllegalArgumentException) {
            return@withContext OidcProviderResult.Failure(
                OidcProviderError.InvalidRequest("OIDC configuration is incomplete."),
            )
        } ?: return@withContext OidcProviderResult.Failure(
            OidcProviderError.InvalidRequest("OIDC is not configured."),
        )
        client.discover()
    }

internal fun buildOidcAuthorizationUrl(
    authorizationEndpoint: String,
    clientId: String,
    redirectUri: String,
    scopes: String,
    state: String,
    codeChallenge: String,
    nonce: String,
): String {
    val query = listOf(
        "response_type" to "code",
        "client_id" to clientId,
        "redirect_uri" to redirectUri,
        "scope" to scopes,
        "state" to state,
        "code_challenge" to codeChallenge,
        "code_challenge_method" to "S256",
        "nonce" to nonce,
    ).joinToString("&") { (key, value) ->
        "${encodeOidcQueryComponent(key)}=${encodeOidcQueryComponent(value)}"
    }
    val separator = when {
        authorizationEndpoint.endsWith('?') || authorizationEndpoint.endsWith('&') -> ""
        '?' in authorizationEndpoint -> "&"
        else -> "?"
    }
    return "$authorizationEndpoint$separator$query"
}

private fun encodeOidcQueryComponent(value: String): String =
    URLEncoder.encode(value, Charsets.UTF_8).replace("+", "%20")

/** Anonymous OIDC status and Authorization Code + PKCE login start routes. */
internal fun Route.configureOidcRoutes(
    oidcStartRateLimiter: BoundedRateLimiter = BoundedRateLimiter(),
    oidcAuthRepo: OidcAuthRepository = OidcAuthRepository(),
    discover: suspend () -> OidcProviderResult<OidcProviderMetadata> = ::discoverOidcFromServerConfig,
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

        val rawBody = call.receiveBoundedText(MAX_JSON_BODY_CHARS)
        if (rawBody == null) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("请求体无效"))
            return@post
        }
        val redirectTo = if (rawBody.isBlank()) {
            "/"
        } else {
            val parsed = try {
                routingJson.decodeFromString<JsonObject>(rawBody)
            } catch (_: Exception) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("请求体无效"))
                return@post
            }
            val rawRedirect = when (val redirectElem = parsed["redirectTo"]) {
                null, JsonNull -> null
                is JsonPrimitive -> {
                    if (!redirectElem.isString) {
                        call.respond(HttpStatusCode.BadRequest, ErrorResponse("请求体无效"))
                        return@post
                    }
                    redirectElem.contentOrNull
                }
                else -> {
                    call.respond(HttpStatusCode.BadRequest, ErrorResponse("请求体无效"))
                    return@post
                }
            }
            oidcSanitizeRedirectTo(rawRedirect)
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
                val status = when (err) {
                    is OidcProviderError.HttpStatus,
                    is OidcProviderError.InvalidResponse,
                    is OidcProviderError.IssuerMismatch,
                    is OidcProviderError.ResponseTooLarge -> HttpStatusCode.BadGateway
                    is OidcProviderError.Timeout,
                    is OidcProviderError.NetworkError,
                    is OidcProviderError.InvalidUrl,
                    is OidcProviderError.InvalidRequest -> HttpStatusCode.ServiceUnavailable
                }
                call.respond(status, ErrorResponse("第三方登录暂不可用"))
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
