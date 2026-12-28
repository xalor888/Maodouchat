package com.maodouchat.server.auth

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

const val OIDC_PKCE_VERIFIER_MIN_LENGTH = 43
const val OIDC_PKCE_VERIFIER_MAX_LENGTH = 128
const val OIDC_STATE_BYTES = 32
const val OIDC_NONCE_BYTES = 32
const val OIDC_CODE_VERIFIER_BYTES = 64
const val OIDC_MAX_REDIRECT_LENGTH = 512
const val OIDC_ANDROID_CALLBACK_REDIRECT = "maodouchat://oidc"
const val OIDC_DEFAULT_CLOCK_SKEW_MS = 30_000L

private val oidcSecureRandom = SecureRandom()
private val oidcBase64UrlEncoder: Base64.Encoder = Base64.getUrlEncoder().withoutPadding()
internal val oidcBase64UrlDecoder: Base64.Decoder = Base64.getUrlDecoder()
internal val oidcJson = Json { ignoreUnknownKeys = true }

private val PKCE_VERIFIER_REGEX = Regex("^[A-Za-z0-9\\-._~]+$")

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

internal fun JsonObject.oidcStringOrNull(key: String): String? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (!primitive.isString) return null
    return primitive.contentOrNull
}
