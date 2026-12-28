package com.maodouchat.server.auth

import com.maodouchat.server.config.ServerConfig

const val DEFAULT_OIDC_HTTP_TIMEOUT_MS = 10_000L
const val DEFAULT_OIDC_MAX_RESPONSE_BYTES = 256 * 1024
const val DEFAULT_OIDC_CACHE_TTL_MS = 3_600_000L
const val DEFAULT_OIDC_JWKS_FORCE_REFRESH_COOLDOWN_MS = 30_000L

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
