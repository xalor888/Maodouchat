package com.maodouchat.server.plugins

import com.maodouchat.server.auth.OidcIdTokenVerificationResult
import com.maodouchat.server.auth.OidcProviderClient
import com.maodouchat.server.auth.OidcProviderError
import com.maodouchat.server.auth.OidcProviderMetadata
import com.maodouchat.server.auth.OidcProviderResult
import com.maodouchat.server.auth.OidcTokenExchangeResult
import com.maodouchat.server.auth.oidcGenerateCodeVerifier
import com.maodouchat.server.auth.oidcGenerateNonce
import com.maodouchat.server.auth.oidcGenerateState
import com.maodouchat.server.auth.oidcPkceChallenge
import com.maodouchat.server.auth.oidcSanitizeRedirectTo
import com.maodouchat.server.auth.oidcSha256Hex
import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.AuthTokenRepository
import com.maodouchat.server.repository.BindIdentityResult
import com.maodouchat.server.repository.InactiveAuthSessionException
import com.maodouchat.server.repository.OidcAuthRepository
import com.maodouchat.server.repository.OidcLoginMode
import com.maodouchat.server.repository.UnlinkIdentityResult
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.getById
import com.maodouchat.server.repository.getSuspendedUntil
import com.maodouchat.server.service.MfaService
import com.maodouchat.server.service.CredentialService
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.isRegistrationAllowed
import com.maodouchat.server.service.isTotpEnabled
import com.maodouchat.server.service.register
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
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
import java.net.URLDecoder
import java.util.UUID

private val oidcRoutesLogger = LoggerFactory.getLogger("OidcRoutes")
private const val DEFAULT_OIDC_PROVIDER = "oidc"
private const val MAX_OIDC_PROVIDER_LENGTH = 64
private const val OIDC_START_RATE_LIMIT_PER_MINUTE = 20
private const val OIDC_CALLBACK_RATE_LIMIT_PER_MINUTE = 20
private const val OIDC_EXCHANGE_RATE_LIMIT_PER_MINUTE = 20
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

private suspend fun exchangeOidcCodeFromServerConfig(
    code: String,
    codeVerifier: String,
): OidcTokenExchangeResult = withContext(Dispatchers.IO) {
    val client = try {
        currentServerOidcClient()
    } catch (_: IllegalArgumentException) {
        return@withContext OidcTokenExchangeResult.Failure(
            OidcProviderError.InvalidRequest("OIDC configuration is incomplete."),
        )
    } ?: return@withContext OidcTokenExchangeResult.Failure(
        OidcProviderError.InvalidRequest("OIDC is not configured."),
    )
    client.exchangeAuthorizationCode(code = code, codeVerifier = codeVerifier)
}

private suspend fun verifyOidcIdTokenFromServerConfig(
    idToken: String,
    expectedNonce: String,
): OidcIdTokenVerificationResult = withContext(Dispatchers.IO) {
    val client = try {
        currentServerOidcClient()
    } catch (_: IllegalArgumentException) {
        return@withContext OidcIdTokenVerificationResult.ProviderError(
            OidcProviderError.InvalidRequest("OIDC configuration is incomplete."),
        )
    } ?: return@withContext OidcIdTokenVerificationResult.ProviderError(
        OidcProviderError.InvalidRequest("OIDC is not configured."),
    )
    client.verifyIdToken(idToken = idToken, expectedNonce = expectedNonce)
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

internal fun buildOidcCallbackRedirectUrl(redirectTo: String?, oidcCode: String): String {
    val base = oidcSanitizeRedirectTo(redirectTo)
    val fragmentIndex = base.indexOf('#')
    val rawPathAndQuery = if (fragmentIndex >= 0) base.substring(0, fragmentIndex) else base
    val fragment = if (fragmentIndex >= 0) base.substring(fragmentIndex) else ""
    // 防止 redirectTo 自带 oidc_code 造成参数污染（客户端取首个会拿到攻击者值）：先剔除同名键。
    val pathAndQuery = if ('?' in rawPathAndQuery) {
        val path = rawPathAndQuery.substringBefore('?')
        val kept = rawPathAndQuery.substringAfter('?').split('&').filter { pair ->
            if (pair.isEmpty()) return@filter false
            val key = runCatching {
                URLDecoder.decode(pair.substringBefore('='), Charsets.UTF_8)
            }.getOrDefault(pair.substringBefore('='))
            key != "oidc_code"
        }
        if (kept.isEmpty()) path else "$path?${kept.joinToString("&")}"
    } else {
        rawPathAndQuery
    }
    val separator = when {
        pathAndQuery.endsWith('?') || pathAndQuery.endsWith('&') -> ""
        '?' in pathAndQuery -> "&"
        else -> "?"
    }
    return "${pathAndQuery}${separator}oidc_code=${encodeOidcQueryComponent(oidcCode)}$fragment"
}

private fun encodeOidcQueryComponent(value: String): String =
    URLEncoder.encode(value, Charsets.UTF_8).replace("+", "%20")

/** OIDC status, PKCE login start/callback, one-time code exchange, and authenticated unlink routes. */
internal fun Route.configureOidcRoutes(
    oidcStartRateLimiter: BoundedRateLimiter = BoundedRateLimiter(),
    oidcCallbackRateLimiter: BoundedRateLimiter = BoundedRateLimiter(),
    oidcExchangeRateLimiter: BoundedRateLimiter = BoundedRateLimiter(),
    oidcAuthRepo: OidcAuthRepository = OidcAuthRepository(),
    userRepo: UserRepository = UserRepository(),
    authTokenRepo: AuthTokenRepository = AuthTokenRepository(),
    discover: suspend () -> OidcProviderResult<OidcProviderMetadata> = ::discoverOidcFromServerConfig,
    exchangeAuthorizationCode: suspend (code: String, codeVerifier: String) -> OidcTokenExchangeResult = ::exchangeOidcCodeFromServerConfig,
    verifyIdToken: suspend (idToken: String, expectedNonce: String) -> OidcIdTokenVerificationResult = ::verifyOidcIdTokenFromServerConfig,
    clockMs: () -> Long = System::currentTimeMillis,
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

        val now = clockMs()
        val consumed = oidcAuthRepo.consumeLoginState(oidcSha256Hex(state), nowMs = now)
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

        // 已绑定账号直接登录；未绑定时默认**绝不按邮箱合并已有账号**（防接管）。
        // 仅当运维显式开启 OIDC_AUTO_LINK_VERIFIED_EMAIL=true 时，才把已验证邮箱匹配的既有账号自动绑定；
        // 或当 OIDC_ALLOW_REGISTRATION=true 且全局允许注册、邮箱已验证且未被占用时创建全新账号。
        val linked = oidcAuthRepo.findIdentity(DEFAULT_OIDC_PROVIDER, identity.subject)
        var userId = linked?.userId
        val verifiedEmail = identity.email?.takeIf { it.isNotBlank() }
        if (userId == null && ServerConfig.oidcAutoLinkVerifiedEmail && verifiedEmail != null) {
            val existing = oidcAuthRepo.findUserByVerifiedEmail(verifiedEmail)
            if (existing != null) {
                when (oidcAuthRepo.bindIdentity(DEFAULT_OIDC_PROVIDER, identity.subject, existing.id, verifiedEmail, clockMs())) {
                    BindIdentityResult.Ok -> userId = existing.id
                    else -> {
                        call.respond(HttpStatusCode.Forbidden, ErrorResponse("第三方登录失败"))
                        return@get
                    }
                }
            }
        }
        if (userId == null) {
            val canRegister = ServerConfig.oidcAllowRegistration &&
                RuntimeConfigService.isRegistrationAllowed() &&
                verifiedEmail != null &&
                !isRegistrationEmailDomainBlocked(verifiedEmail)
            if (!canRegister) {
                call.respond(HttpStatusCode.Forbidden, ErrorResponse("账号未绑定第三方登录", code = "OIDC_ACCOUNT_NOT_LINKED"))
                return@get
            }
            val displayName = identity.name?.takeIf { it.isNotBlank() } ?: verifiedEmail!!.substringBefore('@')
            // 随机不可猜密码：账号只能经 OIDC 登录，或走找回密码后设置密码。
            val randomPassword = oidcGenerateState() + UUID.randomUUID().toString()
            val created = withContext(Dispatchers.IO) {
                CredentialService().register(name = displayName, email = verifiedEmail!!, password = randomPassword)
            }
            if (created == null) {
                // 邮箱已存在：不自动合并，要求先用密码登录后在安全中心绑定。
                call.respond(HttpStatusCode.Forbidden, ErrorResponse("账号未绑定第三方登录", code = "OIDC_ACCOUNT_NOT_LINKED"))
                return@get
            }
            when (oidcAuthRepo.bindIdentity(DEFAULT_OIDC_PROVIDER, identity.subject, created.id, verifiedEmail, clockMs())) {
                BindIdentityResult.Ok -> userId = created.id
                else -> {
                    call.respond(HttpStatusCode.Forbidden, ErrorResponse("第三方登录失败"))
                    return@get
                }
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

    post("/api/auth/oidc/exchange") {
        if (!ServerConfig.oidcEnabled) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("第三方登录未启用"))
            return@post
        }
        if (!oidcExchangeRateLimiter.acquire(call.remoteHost(), maxPerMinute = OIDC_EXCHANGE_RATE_LIMIT_PER_MINUTE)) {
            call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("请求过于频繁，请稍后再试"))
            return@post
        }

        val rawBody = call.receiveBoundedText(MAX_JSON_BODY_CHARS)
        if (rawBody == null || rawBody.isBlank()) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("第三方登录失败", code = "OIDC_CODE_INVALID"))
            return@post
        }
        val parsed = try {
            routingJson.decodeFromString<JsonObject>(rawBody)
        } catch (_: Exception) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("第三方登录失败", code = "OIDC_CODE_INVALID"))
            return@post
        }
        val codeElem = parsed["code"]
        val code = (codeElem as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()
        if (code.isNullOrEmpty()) {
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
        if (withContext(Dispatchers.IO) { MfaService().isTotpEnabled(userId) }) {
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
            val rawBody = call.receiveBoundedText(MAX_JSON_BODY_CHARS)
            if (rawBody == null) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("请求体无效"))
                return@post
            }
            val provider = if (rawBody.isBlank()) {
                DEFAULT_OIDC_PROVIDER
            } else {
                val parsed = try {
                    routingJson.decodeFromString<JsonObject>(rawBody)
                } catch (_: Exception) {
                    call.respond(HttpStatusCode.BadRequest, ErrorResponse("请求体无效"))
                    return@post
                }
                when (val providerElem = parsed["provider"]) {
                    null, JsonNull -> DEFAULT_OIDC_PROVIDER
                    is JsonPrimitive -> {
                        if (!providerElem.isString) {
                            call.respond(HttpStatusCode.BadRequest, ErrorResponse("请求体无效"))
                            return@post
                        }
                        val value = providerElem.contentOrNull?.trim().orEmpty()
                        if (value.isEmpty() || value.length > MAX_OIDC_PROVIDER_LENGTH) {
                            call.respond(HttpStatusCode.BadRequest, ErrorResponse("请求体无效"))
                            return@post
                        }
                        value
                    }
                    else -> {
                        call.respond(HttpStatusCode.BadRequest, ErrorResponse("请求体无效"))
                        return@post
                    }
                }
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
