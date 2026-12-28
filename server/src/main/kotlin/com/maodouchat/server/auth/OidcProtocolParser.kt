package com.maodouchat.server.auth

import com.maodouchat.server.config.normalizeHttpScheme
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

private const val OIDC_MAX_ID_TOKEN_LENGTH = 64 * 1024
private val SAFE_OAUTH_ERROR_REGEX = Regex("^[A-Za-z0-9_.-]{1,64}$")

internal fun parseOidcDiscoveryDocument(
    body: ByteArray,
    expectedIssuer: String,
    allowLoopbackHttp: Boolean,
): OidcProviderResult<OidcProviderMetadata> {
    val root = try {
        oidcJson.parseToJsonElement(body.toString(Charsets.UTF_8)).jsonObject
    } catch (_: Exception) {
        return OidcProviderResult.Failure(OidcProviderError.InvalidResponse("Discovery document is not valid JSON."))
    }

    val returnedIssuerRaw = root.oidcStringOrNull("issuer")
        ?: return OidcProviderResult.Failure(OidcProviderError.IssuerMismatch(expectedIssuer, null))
    val returnedIssuer = normalizeHttpScheme(returnedIssuerRaw)
    if (returnedIssuer != expectedIssuer) {
        return OidcProviderResult.Failure(OidcProviderError.IssuerMismatch(expectedIssuer, returnedIssuer))
    }

    val authEndpoint = root.oidcStringOrNull("authorization_endpoint")
        ?: return OidcProviderResult.Failure(
            OidcProviderError.InvalidResponse("Discovery document missing 'authorization_endpoint'."),
        )
    val tokenEndpoint = root.oidcStringOrNull("token_endpoint")
        ?: return OidcProviderResult.Failure(
            OidcProviderError.InvalidResponse("Discovery document missing 'token_endpoint'."),
        )
    val jwksUri = root.oidcStringOrNull("jwks_uri")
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
            allowLoopbackHttp = allowLoopbackHttp,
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

internal fun parseOidcTokenResponse(body: ByteArray): OidcTokenExchangeResult {
    val root = try {
        oidcJson.parseToJsonElement(body.toString(Charsets.UTF_8)).jsonObject
    } catch (_: Exception) {
        return OidcTokenExchangeResult.Failure(
            OidcProviderError.InvalidResponse("Token response is not valid JSON."),
        )
    }

    val idToken = root.oidcStringOrNull("id_token")?.takeIf { it.isNotBlank() }
        ?: return OidcTokenExchangeResult.Failure(
            OidcProviderError.InvalidResponse("Token response missing 'id_token'."),
        )
    val accessToken = root.oidcStringOrNull("access_token")?.takeIf { it.isNotBlank() }
    val tokenType = root.oidcStringOrNull("token_type")?.takeIf { it.isNotBlank() }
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

internal fun extractSafeOAuthErrorCode(body: ByteArray): String? =
    try {
        val root = oidcJson.parseToJsonElement(body.toString(Charsets.UTF_8)).jsonObject
        root.oidcStringOrNull("error")?.takeIf { SAFE_OAUTH_ERROR_REGEX.matches(it) }
    } catch (_: Exception) {
        null
    }

internal fun extractUnverifiedJwtHeaderKid(idToken: String): Result<String?> {
    if (idToken.length > OIDC_MAX_ID_TOKEN_LENGTH) {
        return Result.failure(IllegalArgumentException("ID token exceeds maximum length."))
    }
    val parts = idToken.split('.')
    if (parts.size != 3 || parts.any { it.isBlank() }) {
        return Result.failure(IllegalArgumentException("Malformed JWT format."))
    }
    return try {
        val headerBytes = oidcBase64UrlDecoder.decode(parts[0])
        val headerObj = oidcJson.parseToJsonElement(headerBytes.toString(Charsets.UTF_8)).jsonObject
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
    } catch (error: Exception) {
        Result.failure(error)
    }
}
