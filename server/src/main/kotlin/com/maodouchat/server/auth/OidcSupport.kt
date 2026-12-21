package com.maodouchat.server.auth

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.auth0.jwt.interfaces.DecodedJWT
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

const val OIDC_PKCE_VERIFIER_MIN_LENGTH = 43
const val OIDC_PKCE_VERIFIER_MAX_LENGTH = 128
const val OIDC_STATE_BYTES = 32
const val OIDC_NONCE_BYTES = 32
const val OIDC_CODE_VERIFIER_BYTES = 64
const val OIDC_MAX_REDIRECT_LENGTH = 512
const val OIDC_ANDROID_CALLBACK_REDIRECT = "maodouchat://oidc"
const val OIDC_DEFAULT_CLOCK_SKEW_MS = 30_000L
private const val OIDC_MIN_RSA_MODULUS_BITS = 2048
private const val OIDC_EC_CURVE_P256 = "P-256"

private val oidcSecureRandom = SecureRandom()
private val oidcBase64UrlEncoder: Base64.Encoder = Base64.getUrlEncoder().withoutPadding()
private val oidcBase64UrlDecoder: Base64.Decoder = Base64.getUrlDecoder()
private val oidcJson = Json { ignoreUnknownKeys = true }

private val PKCE_VERIFIER_REGEX = Regex("^[A-Za-z0-9\\-._~]+$")
private val SUPPORTED_ID_TOKEN_ALGS = setOf("RS256", "ES256")
private val P256_EC_SPEC: ECParameterSpec by lazy {
    AlgorithmParameters.getInstance("EC")
        .apply { init(ECGenParameterSpec("secp256r1")) }
        .getParameterSpec(ECParameterSpec::class.java)
}

/**
 * RFC 7636 PKCE S256 code challenge: base64url(no padding) of SHA-256(ASCII verifier).
 *
 * @throws IllegalArgumentException if [verifier] length is outside 43..128 or contains
 *   characters outside `[A-Za-z0-9-._~]`.
 */
fun oidcPkceChallenge(verifier: String): String {
    require(verifier.length in OIDC_PKCE_VERIFIER_MIN_LENGTH..OIDC_PKCE_VERIFIER_MAX_LENGTH) {
        "PKCE code_verifier length must be between $OIDC_PKCE_VERIFIER_MIN_LENGTH and $OIDC_PKCE_VERIFIER_MAX_LENGTH."
    }
    require(PKCE_VERIFIER_REGEX.matches(verifier)) {
        "PKCE code_verifier must contain only RFC 7636 unreserved ASCII characters."
    }
    val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
    return oidcBase64UrlEncoder.encodeToString(digest)
}

/** Generates a 256-bit random OIDC `state` token (base64url, no padding). */
fun oidcGenerateState(): String = randomBase64Url(OIDC_STATE_BYTES)

/** Generates a 256-bit random OIDC `nonce` token (base64url, no padding). */
fun oidcGenerateNonce(): String = randomBase64Url(OIDC_NONCE_BYTES)

/** Generates a 64-byte random PKCE `code_verifier` (86 base64url chars, no padding). */
fun oidcGenerateCodeVerifier(): String = randomBase64Url(OIDC_CODE_VERIFIER_BYTES)

/** Lowercase hex SHA-256 digest (UTF-8), used for hashing `state` / `nonce` before DB storage. */
fun oidcSha256Hex(value: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
    return buildString(digest.size * 2) {
        for (byte in digest) {
            val v = byte.toInt() and 0xff
            append(HEX_CHARS[v ushr 4])
            append(HEX_CHARS[v and 0x0f])
        }
    }
}

private val HEX_CHARS = "0123456789abcdef".toCharArray()

private fun randomBase64Url(byteCount: Int): String {
    val bytes = ByteArray(byteCount)
    oidcSecureRandom.nextBytes(bytes)
    return oidcBase64UrlEncoder.encodeToString(bytes)
}

/**
 * Sanitizes post-login `redirectTo` to prevent open redirects and header/log injection.
 *
 * Allows only:
 * - the exact Android callback URI `maodouchat://oidc`, or
 * - relative paths starting with a single `/`, not starting with `//`,
 *   containing no `\`, no control characters or Unicode line separators, and length <= 512.
 * Falls back to `/` for any rejected input.
 */
fun oidcSanitizeRedirectTo(raw: String?): String {
    if (raw.isNullOrEmpty()) return "/"
    if (raw == OIDC_ANDROID_CALLBACK_REDIRECT) return OIDC_ANDROID_CALLBACK_REDIRECT
    if (raw.length > OIDC_MAX_REDIRECT_LENGTH) return "/"
    if (!raw.startsWith('/')) return "/"
    if (raw.startsWith("//")) return "/"
    if (raw.any { it == '\\' || it.isISOControl() || it == '\u2028' || it == '\u2029' }) return "/"
    return raw
}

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

private fun validateAudienceClaim(rawAud: Any?, expectedClientId: String): OidcClaimsFailureReason? {
    return when (rawAud) {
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
}

private fun numericDateClaimToMs(raw: Any?): Long? {
    val bd = when (raw) {
        is Byte, is Short, is Int, is Long -> BigDecimal.valueOf((raw as Number).toLong())
        is BigInteger -> BigDecimal(raw)
        is BigDecimal -> raw
        is Double -> if (raw.isFinite()) BigDecimal.valueOf(raw) else return null
        is Float -> if (raw.isFinite()) BigDecimal.valueOf(raw.toDouble()) else return null
        else -> return null
    }
    return try {
        bd.multiply(BigDecimal.valueOf(1_000L))
            .setScale(0, RoundingMode.DOWN)
            .longValueExact()
    } catch (_: ArithmeticException) {
        null
    }
}

private fun saturatingAdd(a: Long, b: Long): Long =
    try {
        Math.addExact(a, b)
    } catch (_: ArithmeticException) {
        if (b >= 0L) Long.MAX_VALUE else Long.MIN_VALUE
    }

sealed class OidcPublicJwk {
    abstract val kid: String?
    abstract val alg: String?
    abstract val use: String?

    data class Rsa(
        override val kid: String?,
        override val alg: String?,
        override val use: String?,
        val publicKey: RSAPublicKey,
    ) : OidcPublicJwk()

    data class Ec(
        override val kid: String?,
        override val alg: String?,
        override val use: String?,
        val publicKey: ECPublicKey,
        val curve: String,
    ) : OidcPublicJwk()
}

/**
 * Parses a JWKS JSON document into supported public signing keys (`RSA` >= 2048-bit and `EC` `P-256`).
 *
 * Non-signing (`use != "sig"`) or unsupported/malformed individual entries are skipped.
 *
 * @throws IllegalArgumentException if [jsonText] is invalid JSON or lacks a `"keys"` array.
 */
fun parseOidcJwkSet(jsonText: String): List<OidcPublicJwk> {
    val root = try {
        oidcJson.parseToJsonElement(jsonText).jsonObject
    } catch (e: Exception) {
        throw IllegalArgumentException("JWKS must be a valid JSON object.", e)
    }
    val keysElement = root["keys"]
    require(keysElement is JsonArray) { "JWKS must contain a 'keys' JSON array." }

    val result = ArrayList<OidcPublicJwk>(keysElement.size)
    for (entry in keysElement) {
        val obj = entry as? JsonObject ?: continue
        parseSingleJwk(obj)?.let(result::add)
    }
    return result
}

private fun parseSingleJwk(obj: JsonObject): OidcPublicJwk? {
    val use = obj.stringOrNull("use")
    if (use != null && use != "sig") return null
    val kid = obj.stringOrNull("kid")
    val alg = obj.stringOrNull("alg")
    return when (obj.stringOrNull("kty")) {
        "RSA" -> parseRsaJwk(obj, kid, alg, use)
        "EC" -> parseEcJwk(obj, kid, alg, use)
        else -> null
    }
}

private fun parseRsaJwk(obj: JsonObject, kid: String?, alg: String?, use: String?): OidcPublicJwk.Rsa? {
    val nRaw = obj.stringOrNull("n") ?: return null
    val eRaw = obj.stringOrNull("e") ?: return null
    return try {
        val n = BigInteger(1, decodeBase64UrlNoPadding(nRaw))
        val e = BigInteger(1, decodeBase64UrlNoPadding(eRaw))
        if (n.bitLength() < OIDC_MIN_RSA_MODULUS_BITS) return null
        if (e <= BigInteger.ONE || !e.testBit(0)) return null
        val publicKey = KeyFactory.getInstance("RSA")
            .generatePublic(RSAPublicKeySpec(n, e)) as RSAPublicKey
        OidcPublicJwk.Rsa(kid = kid, alg = alg, use = use, publicKey = publicKey)
    } catch (_: Exception) {
        null
    }
}

private fun parseEcJwk(obj: JsonObject, kid: String?, alg: String?, use: String?): OidcPublicJwk.Ec? {
    val curve = obj.stringOrNull("crv") ?: return null
    if (curve != OIDC_EC_CURVE_P256) return null
    val xRaw = obj.stringOrNull("x") ?: return null
    val yRaw = obj.stringOrNull("y") ?: return null
    return try {
        val spec = P256_EC_SPEC
        val p = (spec.curve.field as ECFieldFp).p
        val x = BigInteger(1, decodeBase64UrlNoPadding(xRaw))
        val y = BigInteger(1, decodeBase64UrlNoPadding(yRaw))
        if (x < BigInteger.ZERO || x >= p || y < BigInteger.ZERO || y >= p) return null
        // Verify point lies on y^2 = x^3 + a*x + b (mod p)
        val lhs = y.multiply(y).mod(p)
        val rhs = x.pow(3)
            .add(spec.curve.a.multiply(x))
            .add(spec.curve.b)
            .mod(p)
        if (lhs != rhs) return null
        val publicKey = KeyFactory.getInstance("EC")
            .generatePublic(ECPublicKeySpec(ECPoint(x, y), spec)) as ECPublicKey
        OidcPublicJwk.Ec(kid = kid, alg = alg, use = use, publicKey = publicKey, curve = curve)
    } catch (_: Exception) {
        null
    }
}

private fun decodeBase64UrlNoPadding(value: String): ByteArray {
    require(value.isNotBlank() && '=' !in value) { "Invalid base64url value." }
    return oidcBase64UrlDecoder.decode(value)
}

private fun JsonObject.stringOrNull(key: String): String? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (!primitive.isString) return null
    return primitive.contentOrNull
}

enum class OidcSignatureFailureReason {
    MALFORMED_TOKEN,
    UNSUPPORTED_ALGORITHM,
    INVALID_JWKS,
    KID_MISMATCH,
    KEY_NOT_FOUND,
    SIGNATURE_INVALID,
}

sealed class OidcSignatureVerification {
    data class Ok(
        val decodedJwt: DecodedJWT,
        val keyId: String?,
    ) : OidcSignatureVerification()

    data class Failure(
        val reason: OidcSignatureFailureReason,
    ) : OidcSignatureVerification()
}

/**
 * Verifies an ID Token's cryptographic signature against [jwksJson] using RS256 or ES256 only.
 *
 * Does **not** validate `exp`/`nbf`/`iss`/`aud`/`nonce`; pair with [validateOidcIdTokenClaims]
 * (passing [extractOidcJwtClaims]).
 */
fun verifyOidcIdTokenSignature(
    idToken: String,
    jwksJson: String,
    expectedKid: String? = null,
): OidcSignatureVerification {
    val decoded = try {
        JWT.decode(idToken)
    } catch (_: Exception) {
        return OidcSignatureVerification.Failure(OidcSignatureFailureReason.MALFORMED_TOKEN)
    }

    val alg = decoded.algorithm
    if (alg !in SUPPORTED_ID_TOKEN_ALGS) {
        return OidcSignatureVerification.Failure(OidcSignatureFailureReason.UNSUPPORTED_ALGORITHM)
    }

    val tokenKid = decoded.keyId
    if (expectedKid != null && tokenKid != expectedKid) {
        return OidcSignatureVerification.Failure(OidcSignatureFailureReason.KID_MISMATCH)
    }

    val jwks = try {
        parseOidcJwkSet(jwksJson)
    } catch (_: Exception) {
        return OidcSignatureVerification.Failure(OidcSignatureFailureReason.INVALID_JWKS)
    }

    val candidates = jwks.filter { jwk ->
        val keyTypeMatches = when (alg) {
            "RS256" -> jwk is OidcPublicJwk.Rsa
            "ES256" -> jwk is OidcPublicJwk.Ec && jwk.curve == OIDC_EC_CURVE_P256
            else -> false
        }
        val algMatches = jwk.alg == null || jwk.alg == alg
        val kidMatches = tokenKid == null || jwk.kid == tokenKid
        keyTypeMatches && algMatches && kidMatches
    }

    if (candidates.isEmpty()) {
        return OidcSignatureVerification.Failure(OidcSignatureFailureReason.KEY_NOT_FOUND)
    }

    for (jwk in candidates) {
        val algorithm = when (jwk) {
            is OidcPublicJwk.Rsa -> Algorithm.RSA256(jwk.publicKey, null)
            is OidcPublicJwk.Ec -> Algorithm.ECDSA256(jwk.publicKey, null)
        }
        val verified = runCatching { algorithm.verify(decoded) }.isSuccess
        if (verified) {
            return OidcSignatureVerification.Ok(decodedJwt = decoded, keyId = tokenKid)
        }
    }

    return OidcSignatureVerification.Failure(OidcSignatureFailureReason.SIGNATURE_INVALID)
}

/**
 * Decodes a JWT payload into plain Kotlin values while preserving JSON types
 * (e.g. boolean `true` stays `Boolean`, string `"true"` stays `String`).
 */
fun extractOidcJwtClaims(decodedJwt: DecodedJWT): Map<String, Any?> {
    val payloadBytes = oidcBase64UrlDecoder.decode(decodedJwt.payload)
    val payloadObj = oidcJson.parseToJsonElement(payloadBytes.toString(Charsets.UTF_8)).jsonObject
    return payloadObj.mapValues { (_, value) -> jsonElementToAny(value) }
}

private fun jsonElementToAny(element: JsonElement): Any? = when (element) {
    is JsonNull -> null
    is JsonPrimitive -> {
        if (element.isString) {
            element.content
        } else {
            element.booleanOrNull
                ?: element.longOrNull
                ?: element.doubleOrNull
                ?: element.content
        }
    }
    is JsonArray -> element.map(::jsonElementToAny)
    is JsonObject -> element.mapValues { (_, value) -> jsonElementToAny(value) }
}
