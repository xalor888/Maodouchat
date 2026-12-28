package com.maodouchat.server.auth

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.config.normalizeHttpScheme
import java.io.IOException
import java.net.http.HttpTimeoutException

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

            val metadata = when (
                val parsed = parseOidcDiscoveryDocument(
                    body = response.body,
                    expectedIssuer = normalizedConfiguredIssuer,
                    allowLoopbackHttp = config.allowLoopbackHttp,
                )
            ) {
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
        val initialCache = cachedJwks
        if (!force) {
            initialCache?.takeIf { it.jwksUri == metadata.jwksUri && isFresh(it.fetchedAtMs, now) }?.let {
                return OidcProviderResult.Ok(it.json)
            }
        } else if (initialCache != null && isWithinForceRefreshCooldown(initialCache, metadata.jwksUri, now)) {
            // 强制刷新冷却：未知 kid/错签洪泛不能绕过 1h 缓存反复打 IdP。
            return OidcProviderResult.Ok(initialCache.json)
        }

        synchronized(jwksLock) {
            val checkNow = clockMs()
            val lockedCache = cachedJwks
            if (!force) {
                lockedCache?.takeIf { it.jwksUri == metadata.jwksUri && isFresh(it.fetchedAtMs, checkNow) }?.let {
                    return OidcProviderResult.Ok(it.json)
                }
            } else if (lockedCache != null && isWithinForceRefreshCooldown(lockedCache, metadata.jwksUri, checkNow)) {
                return OidcProviderResult.Ok(lockedCache.json)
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

        return parseOidcTokenResponse(response.body)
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
