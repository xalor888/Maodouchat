package com.maodouchat.server.auth

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.config.normalizeHttpScheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.InetAddress
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.time.Duration
import java.util.Base64

const val DEFAULT_OIDC_HTTP_TIMEOUT_MS = 10_000L
const val DEFAULT_OIDC_MAX_RESPONSE_BYTES = 256 * 1024
const val DEFAULT_OIDC_CACHE_TTL_MS = 3_600_000L
const val DEFAULT_OIDC_JWKS_FORCE_REFRESH_COOLDOWN_MS = 30_000L
private const val OIDC_MAX_ID_TOKEN_LENGTH = 64 * 1024
private val SAFE_OAUTH_ERROR_REGEX = Regex("^[A-Za-z0-9_.-]{1,64}$")
private val oidcClientJson = Json { ignoreUnknownKeys = true }

/**
 * Configuration for [OidcProviderClient].
 *
 * [allowLoopbackHttp] defaults to `false` and must stay `false` in production; it only exists
 * to permit `http://localhost` / `127.0.0.1` / `[::1]` mock servers in local tests.
 */
data class OidcClientConfig(
    val issuer: String,
    val clientId: String,
    val clientSecret: String,
    val redirectUri: String,
    val scopes: String = ServerConfig.DEFAULT_OIDC_SCOPES,
    val allowLoopbackHttp: Boolean = false,
    val cacheTtlMs: Long = DEFAULT_OIDC_CACHE_TTL_MS,
    val timeoutMs: Long = DEFAULT_OIDC_HTTP_TIMEOUT_MS,
    val maxResponseBytes: Int = DEFAULT_OIDC_MAX_RESPONSE_BYTES,
    val clockSkewMs: Long = OIDC_DEFAULT_CLOCK_SKEW_MS,
    val jwksForceRefreshCooldownMs: Long = DEFAULT_OIDC_JWKS_FORCE_REFRESH_COOLDOWN_MS,
) {
    init {
        require(cacheTtlMs >= 0L) { "OIDC cacheTtlMs must be non-negative." }
        require(timeoutMs > 0L) { "OIDC timeoutMs must be positive." }
        require(maxResponseBytes > 0) { "OIDC maxResponseBytes must be positive." }
        require(clockSkewMs >= 0L) { "OIDC clockSkewMs must be non-negative." }
        require(jwksForceRefreshCooldownMs >= 0L) { "OIDC jwksForceRefreshCooldownMs must be non-negative." }
    }

    override fun toString(): String =
        "OidcClientConfig(issuer=$issuer, clientId=$clientId, clientSecret=[REDACTED], " +
            "redirectUri=$redirectUri, allowLoopbackHttp=$allowLoopbackHttp)"
}

/** Subset of OpenID Connect Discovery 1.0 metadata required by Authorization Code + PKCE. */
data class OidcProviderMetadata(
    val authorizationEndpoint: String,
    val tokenEndpoint: String,
    val jwksUri: String,
    val issuer: String,
)

/** Verified identity claims extracted from a signature- and claim-validated ID Token. */
data class OidcVerifiedIdentity(
    val subject: String,
    val email: String?,
    val emailVerified: Boolean,
    val name: String?,
)

sealed class OidcProviderError {
    data class InvalidUrl(val field: String, val reason: String) : OidcProviderError()
    data class IssuerMismatch(val expected: String, val actual: String?) : OidcProviderError()
    data class HttpStatus(val statusCode: Int, val oauthError: String? = null) : OidcProviderError()
    data class ResponseTooLarge(val maxBytes: Int) : OidcProviderError()
    data class Timeout(val message: String = "OIDC provider request timed out.") : OidcProviderError()
    data class NetworkError(val message: String) : OidcProviderError()
    data class InvalidResponse(val message: String) : OidcProviderError()
    data class InvalidRequest(val message: String) : OidcProviderError()
}

sealed class OidcProviderResult<out T> {
    data class Ok<T>(val value: T) : OidcProviderResult<T>()
    data class Failure(val error: OidcProviderError) : OidcProviderResult<Nothing>()
}

sealed class OidcTokenExchangeResult {
    data class Success(
        val idToken: String,
        val accessToken: String? = null,
        val tokenType: String? = null,
        val expiresIn: Long? = null,
    ) : OidcTokenExchangeResult() {
        override fun toString(): String =
            "OidcTokenExchangeResult.Success(" +
                "idToken=[REDACTED], " +
                "accessToken=${if (accessToken != null) "[REDACTED]" else "null"}, " +
                "tokenType=$tokenType, " +
                "expiresIn=$expiresIn)"
    }

    data class Failure(val error: OidcProviderError) : OidcTokenExchangeResult()
}

sealed class OidcIdTokenVerificationResult {
    data class Ok(val identity: OidcVerifiedIdentity) : OidcIdTokenVerificationResult()
    data class SignatureFailure(val reason: OidcSignatureFailureReason) : OidcIdTokenVerificationResult()
    data class ClaimsFailure(val reason: OidcClaimsFailureReason) : OidcIdTokenVerificationResult()
    data class ProviderError(val error: OidcProviderError) : OidcIdTokenVerificationResult()
}

data class OidcHttpResponse(
    val statusCode: Int,
    val body: ByteArray,
    val contentType: String? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OidcHttpResponse) return false
        return statusCode == other.statusCode &&
            body.contentEquals(other.body) &&
            contentType == other.contentType
    }

    override fun hashCode(): Int {
        var result = statusCode
        result = 31 * result + body.contentHashCode()
        result = 31 * result + (contentType?.hashCode() ?: 0)
        return result
    }
}

/**
 * Minimal HTTP transport abstraction for [OidcProviderClient] so tests can inject deterministic fakes.
 *
 * Implementations must enforce timeout and response-size limits, disable redirects, and throw
 * [OidcResponseTooLargeException] when a response exceeds the configured byte cap.
 */
interface OidcHttpTransport {
    fun get(url: String): OidcHttpResponse
    fun postForm(url: String, fields: Map<String, String>): OidcHttpResponse
}

class OidcResponseTooLargeException(val maxBytes: Int) : IOException(
    "OIDC provider response exceeded $maxBytes bytes.",
)

/**
 * Default [OidcHttpTransport] backed by JDK 21 `java.net.http.HttpClient`.
 *
 * Redirects are disabled to prevent redirect-based SSRF and HTTPS downgrade attacks.
 */
class JdkOidcHttpTransport(
    private val timeoutMs: Long = DEFAULT_OIDC_HTTP_TIMEOUT_MS,
    private val maxResponseBytes: Int = DEFAULT_OIDC_MAX_RESPONSE_BYTES,
    private val allowLoopbackHttp: Boolean = false,
) : OidcHttpTransport {
    private val timeout: Duration = Duration.ofMillis(timeoutMs)
    private val client: HttpClient = HttpClient.newBuilder()
        .connectTimeout(timeout)
        .followRedirects(HttpClient.Redirect.NEVER)
        .build()

    override fun get(url: String): OidcHttpResponse {
        val uri = validateOidcUrl(url, field = "url", allowLoopbackHttp = allowLoopbackHttp, allowQuery = true)
            .let { errorOrUri ->
                when (errorOrUri) {
                    is UrlValidation.Valid -> errorOrUri.uri
                    is UrlValidation.Invalid -> throw IllegalArgumentException(errorOrUri.error.reason)
                }
            }
        validateResolvedHost(uri)
        val request = HttpRequest.newBuilder(uri)
            .timeout(timeout)
            .header("Accept", "application/json")
            .GET()
            .build()
        return execute(request)
    }

    override fun postForm(url: String, fields: Map<String, String>): OidcHttpResponse {
        val uri = validateOidcUrl(url, field = "url", allowLoopbackHttp = allowLoopbackHttp, allowQuery = true)
            .let { errorOrUri ->
                when (errorOrUri) {
                    is UrlValidation.Valid -> errorOrUri.uri
                    is UrlValidation.Invalid -> throw IllegalArgumentException(errorOrUri.error.reason)
                }
            }
        validateResolvedHost(uri)
        val formBody = encodeFormUrlEncoded(fields)
        val request = HttpRequest.newBuilder(uri)
            .timeout(timeout)
            .header("Accept", "application/json")
            .header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            .POST(HttpRequest.BodyPublishers.ofString(formBody, Charsets.UTF_8))
            .build()
        return execute(request)
    }

    /**
     * DNS 解析后的第二道 SSRF 检查：字面量 IP 已被 [validateOidcUrl] 拦下，但普通域名也可能解析到
     * 回环/私网/链路本地/元数据地址。这里在发请求前解析所有 A/AAAA 记录并拒绝任一命中。
     * （注：JDK HttpClient 会独立再解析一次，仍存在 DNS rebinding TOCTOU 的理论窗口；
     * 生产部署应同时限制 OIDC_ISSUER 为可信域名并监控 DNS。）
     */
    private fun validateResolvedHost(uri: URI) {
        val host = uri.host ?: throw IllegalArgumentException("OIDC endpoint missing host.")
        if (allowLoopbackHttp && isLoopbackHost(host)) return
        val addresses = try {
            InetAddress.getAllByName(host).toList()
        } catch (error: Exception) {
            throw IllegalArgumentException("OIDC endpoint host could not be resolved.", error)
        }
        if (addresses.isEmpty() || addresses.any { isDisallowedAddress(it) }) {
            throw IllegalArgumentException("OIDC endpoint resolved to a disallowed address.")
        }
    }

    private fun execute(request: HttpRequest): OidcHttpResponse {
        val response = client.send(request, HttpResponse.BodyHandlers.ofInputStream())
        val contentType = response.headers().firstValue("Content-Type").orElse(null)
        val bodyStream = response.body()
        return bodyStream.use { stream ->
            val declaredLength = response.headers().firstValueAsLong("Content-Length")
            if (declaredLength.isPresent && declaredLength.asLong > maxResponseBytes) {
                throw OidcResponseTooLargeException(maxResponseBytes)
            }
            val bytes = readInputStreamLimited(stream, maxResponseBytes)
            OidcHttpResponse(
                statusCode = response.statusCode(),
                body = bytes,
                contentType = contentType,
            )
        }
    }

    private fun encodeFormUrlEncoded(fields: Map<String, String>): String =
        fields.entries.joinToString("&") { (key, value) ->
            "${URLEncoder.encode(key, Charsets.UTF_8)}=${URLEncoder.encode(value, Charsets.UTF_8)}"
        }
}

internal fun readInputStreamLimited(input: InputStream, maxBytes: Int): ByteArray {
    val buffer = ByteArrayOutputStream(minOf(maxBytes, 8192))
    val chunk = ByteArray(8192)
    var total = 0
    while (true) {
        val remaining = maxBytes - total
        val toRead = if (remaining > 0) minOf(chunk.size, remaining) else 1
        val read = input.read(chunk, 0, toRead)
        if (read == -1) break
        if (total + read > maxBytes) {
            throw OidcResponseTooLargeException(maxBytes)
        }
        buffer.write(chunk, 0, read)
        total += read
    }
    return buffer.toByteArray()
}

private sealed class UrlValidation {
    data class Valid(val uri: URI, val normalized: String) : UrlValidation()
    data class Invalid(val error: OidcProviderError.InvalidUrl) : UrlValidation()
}

private fun validateOidcUrl(
    raw: String,
    field: String,
    allowLoopbackHttp: Boolean,
    allowQuery: Boolean,
): UrlValidation {
    val trimmed = raw.trim()
    if (trimmed.isBlank()) {
        return UrlValidation.Invalid(OidcProviderError.InvalidUrl(field, "$field must not be blank."))
    }
    val uri = try {
        URI(trimmed)
    } catch (_: Exception) {
        return UrlValidation.Invalid(OidcProviderError.InvalidUrl(field, "$field is not a valid URI."))
    }
    if (!uri.isAbsolute || uri.isOpaque) {
        return UrlValidation.Invalid(OidcProviderError.InvalidUrl(field, "$field must be an absolute URL."))
    }
    val host = uri.host
    if (host.isNullOrBlank()) {
        return UrlValidation.Invalid(OidcProviderError.InvalidUrl(field, "$field must include a valid host."))
    }
    if (uri.rawUserInfo != null) {
        return UrlValidation.Invalid(OidcProviderError.InvalidUrl(field, "$field must not contain userinfo."))
    }
    if (uri.rawFragment != null) {
        return UrlValidation.Invalid(OidcProviderError.InvalidUrl(field, "$field must not contain a fragment."))
    }
    if (!allowQuery && uri.rawQuery != null) {
        return UrlValidation.Invalid(OidcProviderError.InvalidUrl(field, "$field must not contain a query string."))
    }
    val scheme = uri.scheme?.lowercase() ?: ""
    val isHttps = scheme == "https"
    val isAllowedLoopbackHttp = allowLoopbackHttp && scheme == "http" && isLoopbackHost(host)
    if (!isHttps && !isAllowedLoopbackHttp) {
        val reason = if (allowLoopbackHttp) {
            "$field must use https:// (or http:// on a loopback host in test mode)."
        } else {
            "$field must use https://."
        }
        return UrlValidation.Invalid(OidcProviderError.InvalidUrl(field, reason))
    }
    // SSRF 硬防线：拒绝字面量私网/回环/链路本地/元数据 IP（含 IPv4 CGNAT 与 IPv6 ULA）。
    if (isDisallowedLiteralIp(host) && !(allowLoopbackHttp && isLoopbackHost(host))) {
        return UrlValidation.Invalid(
            OidcProviderError.InvalidUrl(field, "$field must not target a private, loopback, or link-local address.")
        )
    }
    val normalizedScheme = scheme + trimmed.substring(trimmed.indexOf("://"))
    return UrlValidation.Valid(uri, normalizedScheme)
}

private fun isDisallowedLiteralIp(host: String): Boolean {
    val normalized = host.removePrefix("[").removeSuffix("]")
    val isV4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""").matches(normalized)
    val isV6 = normalized.contains(':')
    if (!isV4 && !isV6) return false
    val address = runCatching { InetAddress.getByName(normalized) }.getOrNull() ?: return true
    return isDisallowedAddress(address)
}

private fun isDisallowedAddress(address: InetAddress): Boolean {
    if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
        address.isSiteLocalAddress || address.isMulticastAddress
    ) {
        return true
    }
    val bytes = address.address
    if (bytes.size == 4) {
        val a = bytes[0].toInt() and 0xff
        val b = bytes[1].toInt() and 0xff
        if (a == 100 && b in 64..127) return true // 100.64.0.0/10 CGNAT
    } else if (bytes.size == 16) {
        val first = bytes[0].toInt() and 0xff
        if ((first and 0xfe) == 0xfc) return true // fc00::/7 unique local
    }
    return false
}

private fun isLoopbackHost(host: String): Boolean =
    host.equals("localhost", ignoreCase = true) ||
        host == "127.0.0.1" ||
        host == "::1" ||
        host == "[::1]"

/**
 * HTTP client for standard OpenID Connect providers (discovery, JWKS caching, ID Token verification,
 * and authorization code exchange).
 *
 * Security invariants:
 * - Only HTTPS endpoints are accepted (unless [OidcClientConfig.allowLoopbackHttp] is set for tests).
 * - Discovery `issuer` must match the configured issuer (scheme lowercased, trailing `/` trimmed).
 * - Response bodies are capped at [OidcClientConfig.maxResponseBytes] (default 256 KB).
 * - Client secrets, authorization codes, code verifiers, and tokens are never echoed in errors.
 */
class OidcProviderClient(
    private val config: OidcClientConfig,
    private val http: OidcHttpTransport = JdkOidcHttpTransport(
        timeoutMs = config.timeoutMs,
        maxResponseBytes = config.maxResponseBytes,
        allowLoopbackHttp = config.allowLoopbackHttp,
    ),
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private data class CachedMetadata(
        val metadata: OidcProviderMetadata,
        val fetchedAtMs: Long,
    )

    private data class CachedJwks(
        val jwksUri: String,
        val json: String,
        val fetchedAtMs: Long,
    )

    private val metadataLock = Any()
    private val jwksLock = Any()

    @Volatile
    private var cachedMetadata: CachedMetadata? = null

    @Volatile
    private var cachedJwks: CachedJwks? = null

    /**
     * Fetches and validates `${issuer}/.well-known/openid-configuration`.
     * Results are cached for [OidcClientConfig.cacheTtlMs] (default 1 hour) with single-flight locking.
     */
    fun discover(force: Boolean = false): OidcProviderResult<OidcProviderMetadata> {
        val now = clockMs()
        if (!force) {
            cachedMetadata?.takeIf { isFresh(it.fetchedAtMs, now) }?.let {
                return OidcProviderResult.Ok(it.metadata)
            }
        }

        synchronized(metadataLock) {
            val checkNow = clockMs()
            if (!force) {
                cachedMetadata?.takeIf { isFresh(it.fetchedAtMs, checkNow) }?.let {
                    return OidcProviderResult.Ok(it.metadata)
                }
            }

            val issuerValidation = validateOidcUrl(
                raw = config.issuer,
                field = "issuer",
                allowLoopbackHttp = config.allowLoopbackHttp,
                allowQuery = false,
            )
            val normalizedConfiguredIssuer = when (issuerValidation) {
                is UrlValidation.Valid -> normalizeHttpScheme(issuerValidation.normalized)
                is UrlValidation.Invalid -> return OidcProviderResult.Failure(issuerValidation.error)
            }

            val discoveryUrl = "$normalizedConfiguredIssuer/.well-known/openid-configuration"
            val response = when (val result = safeGet(discoveryUrl)) {
                is OidcProviderResult.Ok -> result.value
                is OidcProviderResult.Failure -> return result
            }
            if (response.statusCode !in 200..299) {
                return OidcProviderResult.Failure(OidcProviderError.HttpStatus(response.statusCode))
            }

            val metadata = when (val parsed = parseDiscoveryDocument(response.body, normalizedConfiguredIssuer)) {
                is OidcProviderResult.Ok -> parsed.value
                is OidcProviderResult.Failure -> return parsed
            }
            cachedMetadata = CachedMetadata(metadata = metadata, fetchedAtMs = clockMs())
            return OidcProviderResult.Ok(metadata)
        }
    }

    /**
     * Fetches and validates the provider's JWKS JSON from the discovery document's `jwks_uri`.
     * Results are cached for [OidcClientConfig.cacheTtlMs] (default 1 hour) with single-flight locking.
     */
    fun fetchJwks(force: Boolean = false): OidcProviderResult<String> {
        val metadata = when (val disc = discover(force = false)) {
            is OidcProviderResult.Ok -> disc.value
            is OidcProviderResult.Failure -> return disc
        }

        val now = clockMs()
        if (!force) {
            cachedJwks?.takeIf { it.jwksUri == metadata.jwksUri && isFresh(it.fetchedAtMs, now) }?.let {
                return OidcProviderResult.Ok(it.json)
            }
        } else if (isWithinForceRefreshCooldown(cachedJwks, metadata.jwksUri, now)) {
            // 强制刷新冷却：未知 kid/错签洪泛不能绕过 1h 缓存反复打 IdP。
            return OidcProviderResult.Ok(cachedJwks!!.json)
        }

        synchronized(jwksLock) {
            val checkNow = clockMs()
            if (!force) {
                cachedJwks?.takeIf { it.jwksUri == metadata.jwksUri && isFresh(it.fetchedAtMs, checkNow) }?.let {
                    return OidcProviderResult.Ok(it.json)
                }
            } else if (isWithinForceRefreshCooldown(cachedJwks, metadata.jwksUri, checkNow)) {
                return OidcProviderResult.Ok(cachedJwks!!.json)
            }

            val uriValidation = validateOidcUrl(
                raw = metadata.jwksUri,
                field = "jwks_uri",
                allowLoopbackHttp = config.allowLoopbackHttp,
                allowQuery = true,
            )
            if (uriValidation is UrlValidation.Invalid) {
                return OidcProviderResult.Failure(uriValidation.error)
            }

            val response = when (val result = safeGet(metadata.jwksUri)) {
                is OidcProviderResult.Ok -> result.value
                is OidcProviderResult.Failure -> return result
            }
            if (response.statusCode !in 200..299) {
                return OidcProviderResult.Failure(OidcProviderError.HttpStatus(response.statusCode))
            }

            val jwksJson = response.body.toString(Charsets.UTF_8)
            try {
                parseOidcJwkSet(jwksJson)
            } catch (_: Exception) {
                return OidcProviderResult.Failure(OidcProviderError.InvalidResponse("Invalid JWKS document."))
            }

            cachedJwks = CachedJwks(
                jwksUri = metadata.jwksUri,
                json = jwksJson,
                fetchedAtMs = clockMs(),
            )
            return OidcProviderResult.Ok(jwksJson)
        }
    }

    /**
     * Verifies an ID Token's signature against the provider's JWKS (refreshing JWKS once on
     * key miss or signature failure) and validates standard OIDC claims (`iss`, `aud`, `exp`,
     * `iat`, `nbf`, `nonce`, `sub`).
     */
    fun verifyIdToken(
        idToken: String,
        expectedNonce: String,
        nowMs: Long = clockMs(),
    ): OidcIdTokenVerificationResult {
        val headerKid = extractUnverifiedJwtHeaderKid(idToken).getOrElse {
            return OidcIdTokenVerificationResult.SignatureFailure(OidcSignatureFailureReason.MALFORMED_TOKEN)
        }

        val initialJwks = when (val jwksResult = fetchJwks(force = false)) {
            is OidcProviderResult.Ok -> jwksResult.value
            is OidcProviderResult.Failure -> return OidcIdTokenVerificationResult.ProviderError(jwksResult.error)
        }

        val initialSig = verifyOidcIdTokenSignature(idToken, initialJwks, expectedKid = headerKid)
        val verifiedSig = when (initialSig) {
            is OidcSignatureVerification.Ok -> initialSig
            is OidcSignatureVerification.Failure -> {
                if (shouldRefreshJwksOnFailure(initialSig.reason)) {
                    val refreshedJwks = when (val refresh = fetchJwks(force = true)) {
                        is OidcProviderResult.Ok -> refresh.value
                        is OidcProviderResult.Failure -> {
                            return OidcIdTokenVerificationResult.ProviderError(refresh.error)
                        }
                    }
                    when (val retrySig = verifyOidcIdTokenSignature(idToken, refreshedJwks, expectedKid = headerKid)) {
                        is OidcSignatureVerification.Ok -> retrySig
                        is OidcSignatureVerification.Failure -> {
                            return OidcIdTokenVerificationResult.SignatureFailure(retrySig.reason)
                        }
                    }
                } else {
                    return OidcIdTokenVerificationResult.SignatureFailure(initialSig.reason)
                }
            }
        }

        val claims = try {
            extractOidcJwtClaims(verifiedSig.decodedJwt)
        } catch (_: Exception) {
            return OidcIdTokenVerificationResult.SignatureFailure(OidcSignatureFailureReason.MALFORMED_TOKEN)
        }

        return when (
            val validated = validateOidcIdTokenClaims(
                issuer = normalizeHttpScheme(config.issuer),
                clientId = config.clientId,
                expectedNonce = expectedNonce,
                nowMs = nowMs,
                claims = claims,
                clockSkewMs = config.clockSkewMs,
            )
        ) {
            is OidcClaimsValidation.Ok -> OidcIdTokenVerificationResult.Ok(
                OidcVerifiedIdentity(
                    subject = validated.subject,
                    email = validated.email,
                    emailVerified = validated.emailVerified,
                    name = validated.name,
                ),
            )
            is OidcClaimsValidation.Failure -> OidcIdTokenVerificationResult.ClaimsFailure(validated.reason)
        }
    }

    /**
     * Exchanges an authorization code for tokens using `POST token_endpoint` with
     * `application/x-www-form-urlencoded` body and PKCE `code_verifier`.
     */
    fun exchangeAuthorizationCode(
        code: String,
        codeVerifier: String,
    ): OidcTokenExchangeResult {
        if (code.isBlank()) {
            return OidcTokenExchangeResult.Failure(
                OidcProviderError.InvalidRequest("Authorization code must not be blank."),
            )
        }
        if (codeVerifier.isBlank()) {
            return OidcTokenExchangeResult.Failure(
                OidcProviderError.InvalidRequest("PKCE code_verifier must not be blank."),
            )
        }

        val metadata = when (val disc = discover(force = false)) {
            is OidcProviderResult.Ok -> disc.value
            is OidcProviderResult.Failure -> return OidcTokenExchangeResult.Failure(disc.error)
        }

        val endpointValidation = validateOidcUrl(
            raw = metadata.tokenEndpoint,
            field = "token_endpoint",
            allowLoopbackHttp = config.allowLoopbackHttp,
            allowQuery = true,
        )
        if (endpointValidation is UrlValidation.Invalid) {
            return OidcTokenExchangeResult.Failure(endpointValidation.error)
        }

        val fields = linkedMapOf(
            "grant_type" to "authorization_code",
            "code" to code,
            "redirect_uri" to config.redirectUri,
            "client_id" to config.clientId,
            "client_secret" to config.clientSecret,
            "code_verifier" to codeVerifier,
        )

        val response = when (val result = safePostForm(metadata.tokenEndpoint, fields)) {
            is OidcProviderResult.Ok -> result.value
            is OidcProviderResult.Failure -> return OidcTokenExchangeResult.Failure(result.error)
        }

        if (response.statusCode !in 200..299) {
            val safeErrorCode = extractSafeOAuthErrorCode(response.body)
            return OidcTokenExchangeResult.Failure(
                OidcProviderError.HttpStatus(statusCode = response.statusCode, oauthError = safeErrorCode),
            )
        }

        return parseTokenResponse(response.body)
    }

    private fun parseDiscoveryDocument(
        body: ByteArray,
        expectedIssuer: String,
    ): OidcProviderResult<OidcProviderMetadata> {
        val root = try {
            oidcClientJson.parseToJsonElement(body.toString(Charsets.UTF_8)).jsonObject
        } catch (_: Exception) {
            return OidcProviderResult.Failure(OidcProviderError.InvalidResponse("Discovery document is not valid JSON."))
        }

        val returnedIssuerRaw = root.stringOrNull("issuer")
            ?: return OidcProviderResult.Failure(OidcProviderError.IssuerMismatch(expectedIssuer, null))
        val returnedIssuer = normalizeHttpScheme(returnedIssuerRaw)
        if (returnedIssuer != expectedIssuer) {
            return OidcProviderResult.Failure(OidcProviderError.IssuerMismatch(expectedIssuer, returnedIssuer))
        }

        val authEndpoint = root.stringOrNull("authorization_endpoint")
            ?: return OidcProviderResult.Failure(
                OidcProviderError.InvalidResponse("Discovery document missing 'authorization_endpoint'."),
            )
        val tokenEndpoint = root.stringOrNull("token_endpoint")
            ?: return OidcProviderResult.Failure(
                OidcProviderError.InvalidResponse("Discovery document missing 'token_endpoint'."),
            )
        val jwksUri = root.stringOrNull("jwks_uri")
            ?: return OidcProviderResult.Failure(
                OidcProviderError.InvalidResponse("Discovery document missing 'jwks_uri'."),
            )

        for ((field, value) in listOf(
            "authorization_endpoint" to authEndpoint,
            "token_endpoint" to tokenEndpoint,
            "jwks_uri" to jwksUri,
        )) {
            val validation = validateOidcUrl(
                raw = value,
                field = field,
                allowLoopbackHttp = config.allowLoopbackHttp,
                allowQuery = true,
            )
            if (validation is UrlValidation.Invalid) {
                return OidcProviderResult.Failure(validation.error)
            }
        }

        return OidcProviderResult.Ok(
            OidcProviderMetadata(
                authorizationEndpoint = authEndpoint.trim(),
                tokenEndpoint = tokenEndpoint.trim(),
                jwksUri = jwksUri.trim(),
                issuer = returnedIssuer,
            ),
        )
    }

    private fun parseTokenResponse(body: ByteArray): OidcTokenExchangeResult {
        val root = try {
            oidcClientJson.parseToJsonElement(body.toString(Charsets.UTF_8)).jsonObject
        } catch (_: Exception) {
            return OidcTokenExchangeResult.Failure(
                OidcProviderError.InvalidResponse("Token response is not valid JSON."),
            )
        }

        val idToken = root.stringOrNull("id_token")?.takeIf { it.isNotBlank() }
            ?: return OidcTokenExchangeResult.Failure(
                OidcProviderError.InvalidResponse("Token response missing 'id_token'."),
            )
        val accessToken = root.stringOrNull("access_token")?.takeIf { it.isNotBlank() }
        val tokenType = root.stringOrNull("token_type")?.takeIf { it.isNotBlank() }
        val expiresIn = (root["expires_in"] as? JsonPrimitive)
            ?.takeIf { !it.isString }
            ?.longOrNull

        return OidcTokenExchangeResult.Success(
            idToken = idToken,
            accessToken = accessToken,
            tokenType = tokenType,
            expiresIn = expiresIn,
        )
    }

    private fun extractSafeOAuthErrorCode(body: ByteArray): String? =
        try {
            val root = oidcClientJson.parseToJsonElement(body.toString(Charsets.UTF_8)).jsonObject
            root.stringOrNull("error")?.takeIf { SAFE_OAUTH_ERROR_REGEX.matches(it) }
        } catch (_: Exception) {
            null
        }

    private fun safeGet(url: String): OidcProviderResult<OidcHttpResponse> =
        executeSafely { http.get(url) }

    private fun safePostForm(url: String, fields: Map<String, String>): OidcProviderResult<OidcHttpResponse> =
        executeSafely { http.postForm(url, fields) }

    private fun executeSafely(block: () -> OidcHttpResponse): OidcProviderResult<OidcHttpResponse> {
        val response = try {
            block()
        } catch (_: OidcResponseTooLargeException) {
            return OidcProviderResult.Failure(OidcProviderError.ResponseTooLarge(config.maxResponseBytes))
        } catch (_: HttpTimeoutException) {
            return OidcProviderResult.Failure(OidcProviderError.Timeout())
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return OidcProviderResult.Failure(OidcProviderError.NetworkError("OIDC request interrupted."))
        } catch (_: IllegalArgumentException) {
            return OidcProviderResult.Failure(OidcProviderError.InvalidUrl("url", "Rejected URL."))
        } catch (e: IOException) {
            return OidcProviderResult.Failure(OidcProviderError.NetworkError("OIDC transport error (${e.javaClass.simpleName})."))
        } catch (e: Exception) {
            return OidcProviderResult.Failure(OidcProviderError.NetworkError("OIDC request failed (${e.javaClass.simpleName})."))
        }

        if (response.body.size > config.maxResponseBytes) {
            return OidcProviderResult.Failure(OidcProviderError.ResponseTooLarge(config.maxResponseBytes))
        }
        return OidcProviderResult.Ok(response)
    }

    private fun isWithinForceRefreshCooldown(cached: CachedJwks?, jwksUri: String, nowMs: Long): Boolean {
        val cooldown = config.jwksForceRefreshCooldownMs
        if (cooldown <= 0L || cached == null || cached.jwksUri != jwksUri) return false
        if (nowMs < cached.fetchedAtMs) return false
        return nowMs - cached.fetchedAtMs < cooldown
    }

    private fun isFresh(fetchedAtMs: Long, nowMs: Long): Boolean {
        if (config.cacheTtlMs <= 0L) return false
        return nowMs >= fetchedAtMs && (nowMs - fetchedAtMs) < config.cacheTtlMs
    }

    private fun shouldRefreshJwksOnFailure(reason: OidcSignatureFailureReason): Boolean =
        reason == OidcSignatureFailureReason.KEY_NOT_FOUND ||
            reason == OidcSignatureFailureReason.SIGNATURE_INVALID

    private fun extractUnverifiedJwtHeaderKid(idToken: String): Result<String?> {
        if (idToken.length > OIDC_MAX_ID_TOKEN_LENGTH) {
            return Result.failure(IllegalArgumentException("ID token exceeds maximum length."))
        }
        val parts = idToken.split('.')
        if (parts.size != 3 || parts.any { it.isBlank() }) {
            return Result.failure(IllegalArgumentException("Malformed JWT format."))
        }
        return try {
            val headerBytes = Base64.getUrlDecoder().decode(parts[0])
            val headerObj = oidcClientJson.parseToJsonElement(headerBytes.toString(Charsets.UTF_8)).jsonObject
            val kidElement = headerObj["kid"]
            val kid = when (kidElement) {
                null, JsonNull -> null
                is JsonPrimitive -> {
                    if (!kidElement.isString) {
                        return Result.failure(IllegalArgumentException("JWT header 'kid' must be a string."))
                    }
                    kidElement.contentOrNull
                }
                else -> return Result.failure(IllegalArgumentException("JWT header 'kid' must be a string."))
            }
            Result.success(kid)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun JsonObject.stringOrNull(key: String): String? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (!primitive.isString) return null
        return primitive.contentOrNull
    }

    companion object {
        /** Builds a production-mode client from [ServerConfig] (HTTPS only). */
        fun fromServerConfig(
            http: OidcHttpTransport? = null,
            clockMs: () -> Long = System::currentTimeMillis,
        ): OidcProviderClient {
            require(ServerConfig.oidcConfigured()) {
                "OIDC is not configured in ServerConfig."
            }
            val config = OidcClientConfig(
                issuer = ServerConfig.oidcIssuer,
                clientId = ServerConfig.oidcClientId,
                clientSecret = ServerConfig.oidcClientSecret,
                redirectUri = ServerConfig.oidcRedirectUri,
                scopes = ServerConfig.oidcScopes,
                allowLoopbackHttp = false,
            )
            return OidcProviderClient(
                config = config,
                http = http ?: JdkOidcHttpTransport(
                    timeoutMs = config.timeoutMs,
                    maxResponseBytes = config.maxResponseBytes,
                    allowLoopbackHttp = config.allowLoopbackHttp,
                ),
                clockMs = clockMs,
            )
        }
    }
}
