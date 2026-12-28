package com.maodouchat.server.auth

import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.security.MessageDigest

enum class OidcClaimsFailureReason {
    INVALID_ISSUER_CONFIG,
    INVALID_CLIENT_ID_CONFIG,
    INVALID_NONCE_CONFIG,
    INVALID_CLOCK_SKEW,
    ISSUER_MISSING,
    ISSUER_MISMATCH,
    AUDIENCE_MISSING,
    AUDIENCE_MISMATCH,
    AZP_MISMATCH,
    EXP_MISSING,
    EXP_INVALID,
    TOKEN_EXPIRED,
    IAT_INVALID,
    IAT_IN_FUTURE,
    NBF_INVALID,
    NBF_NOT_YET_VALID,
    NONCE_MISSING,
    NONCE_MISMATCH,
    SUBJECT_MISSING,
    SUBJECT_INVALID,
}

sealed class OidcClaimsValidation {
    data class Ok(
        val subject: String,
        val email: String?,
        val emailVerified: Boolean,
        val name: String?,
    ) : OidcClaimsValidation()

    data class Failure(
        val reason: OidcClaimsFailureReason,
    ) : OidcClaimsValidation()
}

/**
 * Validates OIDC ID Token claims **without** verifying the cryptographic signature.
 *
 * Signature verification must be performed separately via [verifyOidcIdTokenSignature]
 * using JWKS from the provider discovery document.
 *
 * Rules:
 * - `iss`: non-blank string; compared against [issuer] after `trimEnd('/')`.
 * - `aud`: string matching [clientId], or collection/array containing [clientId] as a string.
 * - `exp`: numeric epoch seconds; must satisfy `expMs + clockSkewMs > nowMs`.
 * - `iat` (optional): if present and non-null, numeric epoch seconds; must satisfy `iatMs <= nowMs + clockSkewMs`.
 * - `nbf` (optional): if present and non-null, numeric epoch seconds; must satisfy `nbfMs <= nowMs + clockSkewMs`.
 * - `nonce`: non-blank string matching [expectedNonce] via constant-time byte comparison.
 * - `sub`: non-blank string.
 * - `email_verified`: strict JSON boolean `true` only (`"true"` / `1` yield `false`).
 */
fun validateOidcIdTokenClaims(
    issuer: String,
    clientId: String,
    expectedNonce: String,
    nowMs: Long,
    claims: Map<String, Any?>,
    clockSkewMs: Long = OIDC_DEFAULT_CLOCK_SKEW_MS,
): OidcClaimsValidation {
    val expectedIssuer = issuer.trim().trimEnd('/')
    if (expectedIssuer.isBlank()) return OidcClaimsValidation.Failure(OidcClaimsFailureReason.INVALID_ISSUER_CONFIG)
    val expectedClientId = clientId.trim()
    if (expectedClientId.isBlank()) return OidcClaimsValidation.Failure(OidcClaimsFailureReason.INVALID_CLIENT_ID_CONFIG)
    if (expectedNonce.isBlank()) return OidcClaimsValidation.Failure(OidcClaimsFailureReason.INVALID_NONCE_CONFIG)
    if (clockSkewMs < 0L) return OidcClaimsValidation.Failure(OidcClaimsFailureReason.INVALID_CLOCK_SKEW)

    val rawIss = claims["iss"] as? String
    if (rawIss.isNullOrBlank()) return OidcClaimsValidation.Failure(OidcClaimsFailureReason.ISSUER_MISSING)
    if (rawIss.trimEnd('/') != expectedIssuer) {
        return OidcClaimsValidation.Failure(OidcClaimsFailureReason.ISSUER_MISMATCH)
    }

    val audResult = validateAudienceClaim(claims["aud"], expectedClientId)
    if (audResult != null) return OidcClaimsValidation.Failure(audResult)
    // OIDC Core 1.0 §3.1.3.7：aud 为多值时必须有 azp；azp 存在时必须等于本 client_id。
    val rawAud = claims["aud"]
    val audienceIsMulti = when (rawAud) {
        is Collection<*> -> rawAud.size > 1
        is Array<*> -> rawAud.size > 1
        else -> false
    }
    val rawAzp = claims["azp"]
    if (rawAzp != null) {
        if (rawAzp !is String || rawAzp != expectedClientId) {
            return OidcClaimsValidation.Failure(OidcClaimsFailureReason.AZP_MISMATCH)
        }
    } else if (audienceIsMulti) {
        return OidcClaimsValidation.Failure(OidcClaimsFailureReason.AZP_MISMATCH)
    }

    if (!claims.containsKey("exp") || claims["exp"] == null) {
        return OidcClaimsValidation.Failure(OidcClaimsFailureReason.EXP_MISSING)
    }
    val expMs = numericDateClaimToMs(claims["exp"])
        ?: return OidcClaimsValidation.Failure(OidcClaimsFailureReason.EXP_INVALID)
    if (saturatingAdd(expMs, clockSkewMs) <= nowMs) {
        return OidcClaimsValidation.Failure(OidcClaimsFailureReason.TOKEN_EXPIRED)
    }

    val rawIat = claims["iat"]
    if (rawIat != null) {
        val iatMs = numericDateClaimToMs(rawIat)
            ?: return OidcClaimsValidation.Failure(OidcClaimsFailureReason.IAT_INVALID)
        if (iatMs > saturatingAdd(nowMs, clockSkewMs)) {
            return OidcClaimsValidation.Failure(OidcClaimsFailureReason.IAT_IN_FUTURE)
        }
    }

    val rawNbf = claims["nbf"]
    if (rawNbf != null) {
        val nbfMs = numericDateClaimToMs(rawNbf)
            ?: return OidcClaimsValidation.Failure(OidcClaimsFailureReason.NBF_INVALID)
        if (nbfMs > saturatingAdd(nowMs, clockSkewMs)) {
            return OidcClaimsValidation.Failure(OidcClaimsFailureReason.NBF_NOT_YET_VALID)
        }
    }

    val rawNonce = claims["nonce"] as? String
    if (rawNonce.isNullOrBlank()) return OidcClaimsValidation.Failure(OidcClaimsFailureReason.NONCE_MISSING)
    if (!MessageDigest.isEqual(
            rawNonce.toByteArray(Charsets.UTF_8),
            expectedNonce.toByteArray(Charsets.UTF_8),
        )
    ) {
        return OidcClaimsValidation.Failure(OidcClaimsFailureReason.NONCE_MISMATCH)
    }

    val subject = claims["sub"] as? String
    if (subject.isNullOrBlank()) return OidcClaimsValidation.Failure(OidcClaimsFailureReason.SUBJECT_MISSING)
    if (subject.length > 255 || subject != subject.trim() || subject.any { it.isISOControl() }) {
        return OidcClaimsValidation.Failure(OidcClaimsFailureReason.SUBJECT_INVALID)
    }

    val email = (claims["email"] as? String)?.takeIf { it.isNotBlank() }
    val emailVerified = claims["email_verified"] == true
    val name = (claims["name"] as? String)?.takeIf { it.isNotBlank() }

    return OidcClaimsValidation.Ok(
        subject = subject,
        email = email,
        emailVerified = emailVerified,
        name = name,
    )
}

private fun validateAudienceClaim(rawAud: Any?, expectedClientId: String): OidcClaimsFailureReason? =
    when (rawAud) {
        null -> OidcClaimsFailureReason.AUDIENCE_MISSING
        is String -> {
            if (rawAud.isBlank()) OidcClaimsFailureReason.AUDIENCE_MISSING
            else if (rawAud == expectedClientId) null
            else OidcClaimsFailureReason.AUDIENCE_MISMATCH
        }
        is Collection<*> -> {
            if (rawAud.isEmpty()) OidcClaimsFailureReason.AUDIENCE_MISSING
            else if (rawAud.any { it is String && it == expectedClientId }) null
            else OidcClaimsFailureReason.AUDIENCE_MISMATCH
        }
        is Array<*> -> {
            if (rawAud.isEmpty()) OidcClaimsFailureReason.AUDIENCE_MISSING
            else if (rawAud.any { it is String && it == expectedClientId }) null
            else OidcClaimsFailureReason.AUDIENCE_MISMATCH
        }
        else -> OidcClaimsFailureReason.AUDIENCE_MISMATCH
    }

private fun numericDateClaimToMs(raw: Any?): Long? {
    val decimal = when (raw) {
        is Byte, is Short, is Int, is Long -> BigDecimal.valueOf((raw as Number).toLong())
        is BigInteger -> BigDecimal(raw)
        is BigDecimal -> raw
        is Double -> if (raw.isFinite()) BigDecimal.valueOf(raw) else return null
        is Float -> if (raw.isFinite()) BigDecimal.valueOf(raw.toDouble()) else return null
        else -> return null
    }
    return try {
        decimal.multiply(BigDecimal.valueOf(1_000L))
            .setScale(0, RoundingMode.DOWN)
            .longValueExact()
    } catch (_: ArithmeticException) {
        null
    }
}

private fun saturatingAdd(left: Long, right: Long): Long =
    try {
        Math.addExact(left, right)
    } catch (_: ArithmeticException) {
        if (right >= 0L) Long.MAX_VALUE else Long.MIN_VALUE
    }
