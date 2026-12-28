package com.maodouchat.server.auth

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.auth0.jwt.interfaces.DecodedJWT
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.RSAPublicKeySpec

private const val OIDC_MIN_RSA_MODULUS_BITS = 2048
private const val OIDC_EC_CURVE_P256 = "P-256"
private val SUPPORTED_ID_TOKEN_ALGS = setOf("RS256", "ES256")
private val P256_EC_SPEC: ECParameterSpec by lazy {
    AlgorithmParameters.getInstance("EC")
        .apply { init(ECGenParameterSpec("secp256r1")) }
        .getParameterSpec(ECParameterSpec::class.java)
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
    } catch (error: Exception) {
        throw IllegalArgumentException("JWKS must be a valid JSON object.", error)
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
    val use = obj.oidcStringOrNull("use")
    if (use != null && use != "sig") return null
    val kid = obj.oidcStringOrNull("kid")
    val alg = obj.oidcStringOrNull("alg")
    return when (obj.oidcStringOrNull("kty")) {
        "RSA" -> parseRsaJwk(obj, kid, alg, use)
        "EC" -> parseEcJwk(obj, kid, alg, use)
        else -> null
    }
}

private fun parseRsaJwk(obj: JsonObject, kid: String?, alg: String?, use: String?): OidcPublicJwk.Rsa? {
    val nRaw = obj.oidcStringOrNull("n") ?: return null
    val eRaw = obj.oidcStringOrNull("e") ?: return null
    return try {
        val modulus = BigInteger(1, decodeBase64UrlNoPadding(nRaw))
        val exponent = BigInteger(1, decodeBase64UrlNoPadding(eRaw))
        if (modulus.bitLength() < OIDC_MIN_RSA_MODULUS_BITS) return null
        if (exponent <= BigInteger.ONE || !exponent.testBit(0)) return null
        val publicKey = KeyFactory.getInstance("RSA")
            .generatePublic(RSAPublicKeySpec(modulus, exponent)) as RSAPublicKey
        OidcPublicJwk.Rsa(kid = kid, alg = alg, use = use, publicKey = publicKey)
    } catch (_: Exception) {
        null
    }
}

private fun parseEcJwk(obj: JsonObject, kid: String?, alg: String?, use: String?): OidcPublicJwk.Ec? {
    val curve = obj.oidcStringOrNull("crv") ?: return null
    if (curve != OIDC_EC_CURVE_P256) return null
    val xRaw = obj.oidcStringOrNull("x") ?: return null
    val yRaw = obj.oidcStringOrNull("y") ?: return null
    return try {
        val spec = P256_EC_SPEC
        val prime = (spec.curve.field as ECFieldFp).p
        val coordX = BigInteger(1, decodeBase64UrlNoPadding(xRaw))
        val coordY = BigInteger(1, decodeBase64UrlNoPadding(yRaw))
        if (coordX < BigInteger.ZERO || coordX >= prime || coordY < BigInteger.ZERO || coordY >= prime) return null
        // Verify point lies on y^2 = x^3 + a*x + b (mod p)
        val lhs = coordY.multiply(coordY).mod(prime)
        val rhs = coordX.pow(3)
            .add(spec.curve.a.multiply(coordX))
            .add(spec.curve.b)
            .mod(prime)
        if (lhs != rhs) return null
        val publicKey = KeyFactory.getInstance("EC")
            .generatePublic(ECPublicKeySpec(ECPoint(coordX, coordY), spec)) as ECPublicKey
        OidcPublicJwk.Ec(kid = kid, alg = alg, use = use, publicKey = publicKey, curve = curve)
    } catch (_: Exception) {
        null
    }
}

private fun decodeBase64UrlNoPadding(value: String): ByteArray {
    require(value.isNotBlank() && '=' !in value) { "Invalid base64url value." }
    return oidcBase64UrlDecoder.decode(value)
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
